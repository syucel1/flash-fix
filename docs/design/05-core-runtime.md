# Core Runtime

> **Status:** draft v1 (design commit 3)\
> **Satisfies:** NFR-DET-01..03, NFR-LAT-01..03, NFR-THR-01..02, NFR-POR-03

The core runtime (`tfx_core`) and the shard loop (in `tfx_engine`) are the foundation every other layer stands on. Their job is to make the fast path the default path.

## Memory model

### Rules

1. **No heap allocation after warm-up on shard threads.** All per-session and per-connection memory is reserved when the session is created, sized from configuration.
2. **Allocation is visible.** In debug and test builds a global allocation hook counts allocations per thread. Hot-path tests assert the count stays at zero (`TFX_ASSERT_NO_ALLOC` scope guard).
3. **Ownership is explicit.** Pools and arenas belong to a shard; objects never migrate across shards except through a ring, as bytes.

### Building blocks

| Component | Purpose | Notes |
|---|---|---|
| `Arena` | Bump allocator for start-up and per-session structures | Reset only at session destruction; never on the hot path |
| `FixedPool<T>` | Free-list pool of fixed-size objects (timers, pending sends) | Intrusive free list, cache-line aligned slots, no locking (single owner) |
| `SlabPool` | Pool of byte slabs in a few size classes (256 B, 1 KiB, 4 KiB, 64 KiB) | For outbound encode buffers and large-message spill |
| `InlineVector<T, N>` | Small vector with inline capacity and a hard maximum | Used for field indices; overflow is an error, not a reallocation |
| `HugePageRegion` | Optional 2 MiB / 1 GiB page backing for rings and journals | Linux `MAP_HUGETLB`, falls back to normal pages |

Pool exhaustion is never undefined behaviour (NFR-DET-03). Inbound exhaustion closes the connection with a logged reason; outbound exhaustion returns `Error::Backpressure` to the sender.

## Buffers

### Receive buffer

Each connection owns a **receive ring** sized from `TFX.RecvBufferSize` (default 256 KiB). It must be at least twice the maximum message size.

On Linux the ring is a **virtual-memory mirrored ring**: the same physical pages are mapped twice, back to back. A message that wraps around the end of the ring is therefore always contiguous in virtual memory. This lets the parser and the application see one contiguous `std::span<const std::byte>` with **no copy and no compaction**. On platforms without this trick (Windows), the ring falls back to a linear buffer with occasional compaction, which is a `memmove` of only the partial tail message.

```mermaid
flowchart LR
    subgraph VM["Virtual addresses"]
      A["[0 … N)"] --- B["[N … 2N) (alias of [0 … N))"]
    end
    P["Physical pages (N bytes)"]
    A -.maps.-> P
    B -.maps.-> P
```

Lifetime rule: a `MessageView` handed to the application is valid **until the callback returns**. Applications that need the message later call `view.copy_to(buffer)` or `view.detach(pool)`.

### Send buffer

Outbound messages are encoded directly into the connection's **send ring** (also mirrored where possible). The same bytes are then:

1. appended to the journal with `memcpy` into an mmap region (no syscall), and
2. written to the socket. If the kernel accepts only part, the remainder stays in the send ring and the connection is armed for writability.

Encoding straight into the send ring removes the classic encode → copy-to-socket-buffer step.

## Clocks and timestamps

| Clock | Source | Use |
|---|---|---|
| `MonoClock` | `rdtscp`-calibrated TSC (x86-64, invariant TSC required), `CNTVCT_EL0` (aarch64), `QueryPerformanceCounter` (Windows), with a `steady_clock` fallback | Latency measurement, timers, heartbeats |
| `WallClock` | `clock_gettime(CLOCK_REALTIME)` / `GetSystemTimePreciseAsFileTime` | SendingTime(52), TransactTime(60), schedules |
| `CachedClock` | Snapshot of both clocks taken once per loop iteration | Default for session logic: one clock read per batch, not per message |

- **TSC calibration** runs at start-up (against `CLOCK_MONOTONIC_RAW` over ~100 ms) and is re-checked by the service thread. Drift beyond 1 ppm triggers recalibration and a warning metric.
- **Timestamp formatting** (`YYYYMMDD-HH:MM:SS.sss[sss[sss]]`) is the most expensive per-message field. TuringFix caches the date and second prefix and rewrites only the sub-second digits, falling back to a full format when the second changes. Target cost: < 10 ns per stamp.
- Session state machines receive time as an argument (`Timestamp now`) and never read clocks themselves ([Architecture Overview](04-architecture-overview.md#dependency-rules) rule 3).

## Queues

All inter-thread queues are **bounded**, **lock-free** and **cache-line padded** to avoid false sharing.

| Queue | Producers → consumers | Use |
|---|---|---|
| `SpscRing<T>` | 1 → 1 | Shard → service thread events (log records, metrics deltas) |
| `MpscRing` (bytes) | N → 1 | Application threads → shard send hand-off |
| `SpscByteRing` | 1 → 1 | Variable-length records (log payloads) with length-prefixed slots |

Design notes:
- Head and tail indices sit on separate cache lines. Producers cache the consumer index (and vice versa) to minimise cross-core traffic, as in the LMAX Disruptor and Aeron designs.
- The MPSC ring uses a claim (fetch-add on a 64-bit position) followed by commit (publish a length word), so producers never block each other once a slot is claimed.
- A full queue returns `Error::Backpressure`; it never blocks the shard thread.

## Reactor and threading

### Shard loop

```cpp
// Simplified shard loop (tfx_engine/src/shard.cpp)
while (running_) {
    const auto now = clock_.snapshot();          // one clock read per iteration
    int work = 0;
    work += io_.poll(now, inbound_handler_);      // recv → frame → decode → session → app
    work += send_ring_.drain(now, send_handler_); // cross-thread sends
    work += timers_.expire(now);                  // heartbeats, test requests, logon timeouts
    work += flush_pending_writes(now);            // partial writes, coalesced sends
    idle_.idle(work);                             // busy-spin, yield, back-off or block
}
```

### Idle strategies

| Strategy | Behaviour | When to use |
|---|---|---|
| `BusySpin` | Never sleeps; `pause` instruction between polls | Isolated cores, lowest latency |
| `Yield` | `sched_yield()` when idle | Shared cores, low latency |
| `Backoff` | Spin → yield → park with exponential growth up to a cap | Default for mixed workloads |
| `Blocking` | `epoll_wait` / `WaitForMultipleObjects` with timeout to the next timer | Many idle sessions, development |

### Timers

A **hierarchical timing wheel** (256 slots × 4 levels at 1 ms resolution) handles heartbeat, test-request, logon and logout timeouts, plus reconnect timers. Timers are intrusive nodes in a `FixedPool`, so arming and cancelling are O(1) and allocation-free. Sub-millisecond precision is not needed for session timers.

### CPU placement

- Shards can be pinned (`TFX.ShardCpuAffinity=2,3`) and should run on isolated cores (`isolcpus`, `nohz_full`) for best tails.
- Memory for a shard's sessions is allocated **on the shard thread after pinning**, so first-touch NUMA placement puts it on the local node.
- The service thread is pinned to a housekeeping core by default and never shares a core with a shard.

### Session → shard assignment

Sessions are assigned at start-up by configuration (`TFX.Shard=<n>`) or round-robin. Acceptor connections are accepted by a listener on the service thread, matched to a session by Logon contents, and the socket is then **handed over to the owning shard** through a control ring. After hand-over, the shard performs all reads and writes on the socket.

## Error handling

Details are in [ADR-0004](adr/0004-error-handling.md). In summary:

- Hot-path functions return `tfx::Expected<T, tfx::Error>` (a small C++20 `std::expected`-like type, replaced by `std::expected` once C++23 is the baseline). `Error` is a 32-bit code plus an optional static context string, with no allocation.
- Exceptions are allowed only during configuration, start-up and in tools. The library is compiled so that an exception thrown on a shard thread terminates with a diagnostic rather than unwinding through the event loop.
- Protocol errors (bad checksum, missing required field, sequence too low) are **values**, not exceptions. They feed into the session state machine, which decides on Reject, Logout or disconnect as the specification requires.
- Invariant violations (`TFX_ASSERT`) abort in debug builds and log plus count in release builds, unless they are flagged as fatal.

## Fixed-point decimal

Prices and quantities are `tfx::Decimal`: a 64-bit signed mantissa plus a base-10 exponent (−18 … +18). Parsing and formatting are exact and branch-light. Conversion to `double` is explicit and never happens inside the engine. Values that do not fit 64 bits (rare, e.g. some notional amounts) use `Decimal128` with the same interface.
