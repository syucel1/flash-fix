# Core Runtime

> **Status:** draft v2 (Java rework, design commit 12)\
> **Satisfies:** NFR-DET-01..05, NFR-LAT-01..03, NFR-THR-01..02, NFR-POR-01..03, ADR-0008, ADR-0009

The core runtime (`turingfix-core`) and the shard loop (in `turingfix-engine`) are the foundation every other layer stands on. Their job is to make the fast path the default path, and to make the zero-GC path the only path.

## Zero-GC memory model

### Where data lives

| Data | Location | Why |
|---|---|---|
| Receive and send buffers, journal segments, log rings, cross-thread rings | **Off-heap** (`Bytes` over a direct `ByteBuffer` on Java 21, or a `MemorySegment` on 22+) | Large, long-lived, zero-copy I/O with NIO, mappable to files, invisible to the GC |
| Message flyweights, session state, field index arrays, pools | **On-heap, allocated once** at session creation or warm-up | Small, cache-friendly; never freed in steady state, so they tenure once and are never collected |
| Per-message objects | **None** | Messages are read and written in place through flyweights |

### Rules

1. **No allocation after warm-up on shard threads** ([ADR-0008](adr/0008-zero-gc-programming-model.md)). All per-session and per-connection memory is reserved when the session is created, sized from configuration.
2. **Allocation is visible.** Tests wrap hot paths in `AllocationGuard.assertNoAllocation(() -> …)`, which compares `ThreadMXBean.getThreadAllocatedBytes()` before and after. Integration and soak tests also run under the **Epsilon GC** with a small heap.
3. **Ownership is explicit.** Pools belong to a shard. Objects never migrate across shards; only bytes move between threads, through rings.

### Building blocks

| Component | Purpose | Notes |
|---|---|---|
| `Bytes` | Off-heap byte region with primitive accessors (`getByte`, `getIntLE`, `getLongLE`, `putLongBE`, bulk copy, ASCII helpers) | Java 21: `ByteBuffer` + `byteBufferViewVarHandle`. Java 22+: `MemorySegment` + `ValueLayout`. Selected from a multi-release JAR ([ADR-0009](adr/0009-off-heap-memory-and-dependencies.md)) |
| `AsciiView` | Reusable `CharSequence` over a slice of `Bytes` | `equals`, `hashCode`, `compareTo` without allocation; `toString()` exists but is named and banned in `@HotPath` code |
| `MutableAsciiBuffer` | Caller-owned buffer for keeping text beyond a callback | Fixed capacity, set from configuration |
| `ObjectPool<T>` | Bounded pool of pre-constructed objects (pending sends, timers, held messages) | Array-backed free list, single owner, no locking |
| Primitive collections | `Int2ObjectHashMap`, `Long2LongHashMap`, `IntArrayList`, `LongHashSet` | Open addressing, no boxing; algorithms after Agrona's, implemented in-house |
| `Decimal` | Mutable fixed-point value: `long mantissa`, `int scale` | Exact parse and format; no `BigDecimal` and no `double` on the wire path |

Pool exhaustion is never silent (NFR-DET-03). Inbound exhaustion closes the connection with a logged reason; outbound exhaustion returns `Status.BACKPRESSURE` to the sender.

## Buffers

### Receive buffer

Each connection owns an off-heap **receive buffer** sized from `TFX.RecvBufferSize` (default 256 KiB). It must be at least twice the maximum message size.

The JVM offers no portable way to map the same physical pages twice (the "mirrored ring" trick), so TuringFix uses a **linear buffer with lazy compaction**:

```mermaid
flowchart LR
    A["[consumed …"] --> B["… complete messages …"] --> C["… partial tail ]"] --> D["free space"]
    C -. "when free space < MaxMessageSize:<br/>copy only the partial tail to offset 0" .-> A
```

- `channel.read(buffer)` appends bytes after the current write position.
- The framer emits complete messages as offset/length pairs into the same buffer, so the parser and the application read the bytes **where they arrived**.
- When free space falls below `MaxMessageSize`, the **partial tail** (at most one incomplete message) is moved to offset 0. On a busy connection this is a copy of a few hundred bytes now and then, far cheaper than copying every message.

Lifetime rule: a `MessageView` handed to the application is valid **until the callback returns**. Applications that need the message later call `view.copyTo(MutableBytes)`, or `view.detach(pool)`, which returns a pooled holder.

### Send buffer

Outbound messages are encoded directly into the connection's off-heap **send buffer**. The same bytes are then:

1. appended to the journal by a bulk copy into a mapped segment (no syscall), and
2. written with `channel.write(buffer)`. If the kernel accepts only part, the remainder stays in the send buffer and the connection is armed for writability.

Encoding straight into the send buffer removes the classic encode → copy-to-socket-buffer step. Because the buffer is direct (off-heap), the JDK does not copy it into a temporary native buffer on `write`, as it would for a heap `ByteBuffer`.

## Clocks and timestamps

| Clock | Source | Use |
|---|---|---|
| `NanoClock` | `System.nanoTime()` (an intrinsic; vDSO-backed on Linux) | Latency measurement, timers, heartbeats |
| `EpochNanoClock` | `System.currentTimeMillis()` calibrated against `nanoTime()` at start-up and periodically by the service thread; nanosecond resolution via `Instant`-free arithmetic | SendingTime(52), TransactTime(60), schedules |
| `CachedClock` | Snapshot of both clocks taken once per loop iteration | Default for session logic: one clock read per batch, not per message |
| `ManualClock` | Test clock | Unit, conformance and schedule tests |

- **Calibration drift** is checked every second by the service thread. Drift beyond 50 µs triggers recalibration and a metric (`tfx_clock_drift_ns`).
- **Timestamp formatting** (`YYYYMMDD-HH:MM:SS.sss[sss[sss]]`) is the most expensive per-message field. TuringFix caches the date and second prefix as pre-rendered ASCII bytes, and rewrites only the sub-second digits, falling back to a full format when the second changes. No `java.time` objects are created. Target cost: < 15 ns per stamp.
- Session state machines receive time as an argument (`long nowNanos`) and never read clocks themselves ([Architecture Overview](04-architecture-overview.md#dependency-rules) rule 3).

## Queues

All inter-thread queues are **bounded**, **lock-free** and **padded** against false sharing (field padding by class hierarchy, as in Agrona and the LMAX Disruptor, since `@Contended` needs a JVM flag).

| Queue | Producers → consumers | Use |
|---|---|---|
| `SpscRing` (records over `Bytes`) | 1 → 1 | Shard → service thread events (log records, metrics, journal notifications) |
| `MpscRing` (records over `Bytes`) | N → 1 | Application threads → shard send hand-off |
| `ControlRing` | 1 → 1 per direction | Service thread ↔ shard commands (socket hand-over, admin commands) |

Design notes:
- Records are length-prefixed byte slots in an off-heap ring, so moving data between threads never allocates.
- Head and tail positions sit in separately padded fields. Producers cache the consumer position (and vice versa) to minimise cross-core traffic.
- Ordering uses `VarHandle` acquire/release (`getAcquire`, `setRelease`) and `getAndAdd` for MPSC claims. No `synchronized`, no `java.util.concurrent` locks.
- A full queue returns `Status.BACKPRESSURE`. It never blocks the shard thread.
- Socket hand-over passes a reference to a pre-allocated `ConnectionHandoff` holder. Holders are recycled through a pool owned by the service thread, so the steady state stays allocation-free.

## Reactor and threading

### Shard loop

```java
// Simplified shard loop (turingfix-engine, io.turingfix.engine.internal.Shard)
@HotPath
public void run() {
    while (running) {
        clock.update();                                   // one clock read per iteration
        final long now = clock.nanos();
        int work = 0;
        work += poller.poll(now);                         // read → frame → decode → session → app
        work += sendRing.drain(sendHandler, now);         // cross-thread sends
        work += controlRing.drain(controlHandler, now);   // hand-overs, admin commands
        work += timers.expire(now);                       // heartbeats, test requests, timeouts
        work += flushPendingWrites(now);                  // partial writes, coalesced sends
        idle.idle(work);                                  // busy-spin, yield, back-off or park
    }
}
```

### Idle strategies

| Strategy | Behaviour | When to use |
|---|---|---|
| `BusySpinIdle` | Never sleeps; `Thread.onSpinWait()` between polls | Isolated cores, lowest latency |
| `YieldIdle` | `Thread.yield()` when idle | Shared cores, low latency |
| `BackoffIdle` | Spin → yield → `LockSupport.parkNanos` with exponential growth up to a cap | Default for mixed workloads |
| `BlockingIdle` | `Selector.select(timeout)` up to the next timer | Many idle sessions, development |

### Timers

A **hierarchical timing wheel** (256 slots × 4 levels at 1 ms resolution) handles heartbeat, test-request, logon, logout and reconnect timers. Timers are pooled objects with intrusive links, so arming and cancelling are O(1) and allocation-free.

### CPU placement and JVM settings

- Shards should run on isolated cores (`isolcpus`, `nohz_full`). Pinning is done with OS tools (`taskset`, cgroups cpusets) or by an optional affinity hook (`TFX.AffinityProvider`), for example backed by the OpenHFT Affinity library supplied by the user. The core adds no native dependency.
- Pools and buffers for a shard's sessions are allocated **on the shard thread** during start-up, so first-touch NUMA placement puts them on the local node.
- Recommended JVM flags (documented and checked at start-up with warnings):

| Flag | Purpose |
|---|---|
| `-XX:+AlwaysPreTouch`, fixed `-Xms` = `-Xmx` | No heap growth or page faults at runtime |
| `-XX:+UseZGC` (or `-XX:+UseParallelGC`) | Any collector works, since none should run; ZGC keeps any accidental collection short |
| `-XX:+UnlockDiagnosticVMOptions -XX:GuaranteedSafepointInterval=0` | Avoid periodic safepoints when nothing needs one |
| `-Xlog:safepoint*,gc*:file=…` | Evidence: zero GCs and short safepoints in production |
| `-XX:+UseEpsilonGC` | Tests only: prove zero allocation |

### Warm-up (NFR-DET-05)

`Engine.warmUp(WarmUpOptions)` runs before sessions go live. It drives every hot path with synthetic messages through in-memory loopback sessions: tagvalue and SBE decode and encode for every generated message type in use, every session FSM path, journal append and replay, logging, and timers. It continues until the JIT reports the hot methods C2-compiled (checked through JFR compilation events, or a configured iteration count), and until pools reach their steady size. Warm-up traffic never touches real journals or sockets.

### Session → shard assignment

Sessions are assigned at start-up by configuration (`TFX.Shard=<n>`) or round-robin. Acceptor connections are accepted by a listener on the service thread, matched to a session by Logon contents, and the channel is then **handed over to the owning shard** through a control ring. After hand-over, the shard performs all reads and writes on the channel.

## Error handling

Details are in [ADR-0008](adr/0008-zero-gc-programming-model.md). In summary:

- Hot-path methods return an `int` or `long` **status** (≥ 0 success or a value; < 0 an error code from `io.turingfix.core.Status`). Detail, such as the offending tag, goes into a per-thread reusable `ErrorInfo` flyweight.
- Exceptions are used only for programming errors, start-up and configuration failures, and tools. A shard thread catches anything that escapes a callback at the loop boundary: the affected session is disconnected, the event is logged, and the shard continues (or the process halts, if `TFX.OnCallbackException=halt`).
- Protocol errors (bad checksum, missing required field, sequence too low) are **values**. The session state machine decides on Reject, Logout or disconnect, as the specification requires.

## Fixed-point decimal

Prices and quantities are `Decimal`: a mutable flyweight holding a 64-bit signed mantissa and a base-10 scale (0 … 18). Parsing and formatting are exact and branch-light, and work directly on ASCII bytes. Conversion to `double` is explicit (`toDouble()`) and never happens inside the engine. Values beyond 18 significant digits are rejected with reason 6 (incorrect data format), unless the field is configured as `LargeDecimal`, which uses two longs.
