# Performance Engineering and Benchmarks

> **Status:** draft v1 (design commit 8)\
> **Satisfies:** G2, G3, NFR-LAT-01..03, NFR-THR-01..02, NFR-TST-03

## Targets

From [Vision and Goals](01-vision-and-goals.md#success-metrics), restated with the benchmark that proves each one:

| Target | Value | Benchmark |
|---|---|---|
| Tagvalue decode + validate, ExecutionReport ~200 B | ≤ 150 ns | `bench/codec/decode_exec_report` |
| Tagvalue encode from template, NewOrderSingle | ≤ 80 ns | `bench/codec/encode_nos_template` |
| SBE decode, NewOrderSingle | ≤ 25 ns | `bench/sbe/decode_nos` |
| Application-to-wire p50 / p99, kernel TCP | ≤ 1.5 µs / ≤ 4 µs | `bench/e2e/client_latency --transport=epoll` |
| Application-to-wire p50 / p99, kernel bypass | ≤ 500 ns / ≤ 2 µs | `bench/e2e/client_latency --transport=onload\|tcpdirect` |
| Round trip (ping-pong) p50, loopback | ≤ 5 µs (kernel), ≤ 2 µs (bypass) | `bench/e2e/rtt` |
| Throughput, one session | ≥ 1 M msg/s | `bench/e2e/server_throughput` |
| Steady-state tail | p99.9 ≤ 3 × p50 | all e2e benchmarks |
| Allocations after warm-up | 0 | e2e benchmarks run with the allocation counter |

## Latency budget (inbound ExecutionReport → application → outbound order, tagvalue, bypass)

| Stage | Budget |
|---|---|
| NIC → user space (Onload/TCPDirect receive) | ~300–600 ns (hardware and stack dependent) |
| Framing + checksum | 15 ns |
| Tokenize + structure + validate | 115 ns |
| Session checks (sequence, CompIDs, PossDup) | 15 ns |
| Dispatch to handler | 5 ns |
| *Application logic* | *user's* |
| Encode from template + stamp header + checksum | 60 ns |
| Journal append (memcpy + CRC) | 40 ns |
| User space → NIC (bypass send) | ~200–400 ns |
| **TuringFix's own share** | **≈ 250 ns** |

The engine's share must stay well below the network stack's. Beyond that point, further gains come from the transport (bypass, NIC tuning), not from the codec.

## Techniques

| Area | Technique | Where documented |
|---|---|---|
| Memory | Pre-sized pools and arenas, no hot-path allocation, huge pages, NUMA first-touch | [Core Runtime](05-core-runtime.md#memory-model) |
| Buffers | Mirrored rings: zero-copy receive and encode-in-place send | [Core Runtime](05-core-runtime.md#buffers) |
| Parsing | SIMD delimiter scan, SWAR integers, length-skip for data fields, tiny hash index | [Tagvalue Codec](07-tagvalue-codec.md#parsing) |
| Validation | Precomputed bitmaps, bitset required-check, lazy type checks (opt.) | [Tagvalue Codec](07-tagvalue-codec.md#validation) |
| Encoding | Right-aligned header gap, incremental checksum, templates, cached timestamp prefix | [Tagvalue Codec](07-tagvalue-codec.md#serialisation) |
| Threading | Shard-per-core run-to-completion, single-writer state, lock-free rings | [ADR-0002](adr/0002-shard-per-core-threading.md) |
| Time | One TSC read per loop iteration, cached wall clock | [Core Runtime](05-core-runtime.md#clocks-and-timestamps) |
| Persistence | mmap journal, memcpy append, ahead-of-time segment mapping | [Persistence](09-persistence-and-recovery.md#journal-format-default-store) |
| Observability | Binary records to SPSC rings, deferred formatting | [Observability](15-observability-and-metrics.md) |
| I/O | Busy polling, kernel bypass, write coalescing, kTLS | [Transport](11-transport-and-io.md) |
| Binary stack | SBE fixed offsets, FIXP minimal headers | [Binary Stack](10-binary-stack-sbe-sofh-fixp.md) |
| Code | Static polymorphism, `noexcept`, no exceptions, LTO, PGO builds for release | [Build](18-build-and-repository-layout.md) |

## Benchmark suite

```
bench/
├── micro/            Google Benchmark: decimal, timestamps, SWAR, rings, pools, CRC
├── codec/            decode/encode per message type × size × validation level × SIMD flavour
├── sbe/              SBE encode/decode, SOFH framing
├── session/          FSM throughput (events/s), resend generation, gap handling
├── store/            journal append, recovery time vs journal size
└── e2e/              tfxbench scenarios over real sockets
    ├── client_latency      application-to-wire (Coreware-compatible methodology)
    ├── server_throughput   single session, loopback, 1 M messages
    ├── rtt                 ping-pong between two engines
    ├── fanout              N sessions per shard, scaling with shards
    └── resend_storm        large gap recovery under load
```

### Cross-engine comparison

`bench/compare/` contains adapters running the **same scenario** on QuickFIX C++, Fix8, llfix and TuringFix, mirroring the published methodology of the open fix-engine-benchmarks project:

- NewOrderSingle with a 2-entry repeating group, validation **on**, 1 M messages.
- Client latency: RDTSCP timestamp before `send` → after the syscall returns (application-to-wire).
- Server throughput: a single loopback session; rate measured from the first to the last message.
- Results are published as full percentile tables (p50 … p99.99, max) plus raw `.hgrm` files, with the exact hardware, kernel, compiler, flags and tuning.

## Methodology

Benchmarks are only as good as their methodology. Rules:

1. **Hardware and OS disclosure** in every report: CPU model and microcode, frequency policy, kernel, NIC, BIOS settings (C-states, turbo, SMT), compiler and flags.
2. **Isolation:** `isolcpus`/`nohz_full`/`rcu_nocbs` on benchmark cores, IRQ affinity away from them, fixed CPU frequency (performance governor, turbo either fixed on or off, and stated), SMT off for latency runs.
3. **Warm-up** (≥ 100 k messages) excluded from results. Steady-state runs of ≥ 1 M samples.
4. **Coordinated omission correction:** load generators send on a fixed schedule and measure from the *intended* send time, so stalls are not hidden (Gil Tene's guidance; HdrHistogram's `recordValueWithExpectedInterval`).
5. **Distributions, not averages:** report p50, p90, p99, p99.9, p99.99 and max, plus histograms. Averages are never quoted alone.
6. **Repetition:** each configuration runs ≥ 5 times. Report the median run and the spread. Any run differing by > 10% is investigated.
7. **Same harness for every engine** in comparisons. No vendor-supplied numbers are mixed into TuringFix tables.
8. **Hardware counters** (instructions, cycles, cache misses, branch misses per message, via `perf stat` / libpfm4) are recorded for codec benchmarks, to explain changes rather than just detect them.

## Regression gates (NFR-TST-03)

- A dedicated, isolated CI runner executes the `micro`, `codec`, `sbe` and `session` suites on every labelled PR and nightly on `main`.
- Each tracked benchmark's median over 10 repetitions is compared with a rolling baseline. A regression > 5% fails the job, unless the PR carries an approved `perf-accepted` label with a justification.
- e2e latency suites run nightly on lab hardware. Trends are charted and published with each release.
- Instruction count per message (deterministic, unaffected by noise) is a second, tighter gate for codec benchmarks (> 2% increase is flagged).

## Profiling toolkit

`perf record/annotate`, `perf c2c` (false sharing), Intel VTune / AMD uProf (top-down microarchitecture analysis), `llvm-mca` for hot loops, `bpftrace` for kernel-side latency, and NIC hardware timestamps for wire-to-wire validation. Each optimisation PR includes before/after counters from at least one of these.
