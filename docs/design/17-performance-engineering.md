# Performance Engineering and Benchmarks

> **Status:** draft v2 (Java rework, design commit 15)\
> **Satisfies:** G2, G3, NFR-LAT-01..03, NFR-THR-01..02, NFR-DET-01..05, NFR-TST-03

## Targets

From [Vision and Goals](01-vision-and-goals.md#success-metrics), restated with the benchmark that proves each one. All figures are measured on HotSpot C2 after warm-up:

| Target | Value | Benchmark |
|---|---|---|
| Tagvalue decode + validate, ExecutionReport ~200 B | ≤ 250 ns | `bench/codec` JMH `DecodeExecutionReport` |
| Tagvalue encode from template, NewOrderSingle | ≤ 120 ns | `bench/codec` JMH `EncodeNosTemplate` |
| SBE decode, NewOrderSingle | ≤ 40 ns | `bench/sbe` JMH `DecodeNos` |
| Application-to-wire p50 / p99, kernel TCP | ≤ 2 µs / ≤ 6 µs | `tfxbench client-latency --poller=busy-poll` |
| Application-to-wire p50 / p99, Onload | ≤ 1 µs / ≤ 3 µs | `onload tfxbench client-latency` |
| Round trip (ping-pong) p50, loopback | ≤ 8 µs (kernel), ≤ 3 µs (Onload) | `tfxbench rtt` |
| Throughput, one session | ≥ 1 M msg/s | `tfxbench server-throughput` |
| Steady-state tail | p99.9 ≤ 4 × p50 | all e2e benchmarks |
| Allocation after warm-up | 0 bytes on shard threads | all e2e benchmarks, `ThreadMXBean` + JFR |
| GC events in a 1-hour steady-state run | 0 | `tfxbench soak --duration=1h` |

## Latency budget (inbound ExecutionReport → application → outbound order, tagvalue, Onload)

| Stage | Budget |
|---|---|
| NIC → JVM (Onload receive, `read()` returns) | ~400–800 ns (hardware and stack dependent) |
| Framing + checksum | 25 ns |
| Tokenize + structure + validate | 210 ns |
| Session checks (sequence, CompIDs, PossDup) | 20 ns |
| Dispatch to handler | 10 ns |
| *Application logic* | *user's* |
| Encode from template + stamp header + checksum | 90 ns |
| Journal append (copy + CRC32C) | 60 ns |
| JVM → NIC (`write()` under Onload) | ~300–500 ns |
| **TuringFix's own share** | **≈ 400 ns** |

The engine's share must stay well below the network stack's. Beyond that point, further gains come from the transport (Onload tuning, native pollers post-1.0), not from the codec.

## Techniques

| Area | Technique | Where documented |
|---|---|---|
| Garbage | Flyweights, pools, primitive collections, no boxing, no capturing lambdas, no `String` on hot paths | [ADR-0008](adr/0008-zero-gc-programming-model.md) |
| Memory | Off-heap `Bytes` (VarHandle / FFM), direct buffers for zero-copy NIO, pre-touched pages, first-touch NUMA | [Core Runtime](05-core-runtime.md#zero-gc-memory-model) |
| Parsing | 8-byte SWAR scanning, SWAR integers, length-skip for data fields, `int[]` hash index; optional Vector API | [Tagvalue Codec](07-tagvalue-codec.md#parsing) |
| Validation | Precomputed `long[]` bitmaps, bitset required check, lazy type checks (optional) | [Tagvalue Codec](07-tagvalue-codec.md#validation) |
| Encoding | Right-aligned header gap, incremental checksum, templates, cached timestamp prefix | [Tagvalue Codec](07-tagvalue-codec.md#serialisation) |
| JIT friendliness | `final` classes, monomorphic call sites, counted loops for bounds-check hoisting, small methods for inlining; verified with JITWatch / `-XX:+PrintInlining` | [Build](18-build-and-repository-layout.md#coding-standards) |
| Warm-up | `Engine.warmUp()` exercises all hot paths until C2-compiled, before going live | [Core Runtime](05-core-runtime.md#warm-up-nfr-det-05) |
| Threading | Shard-per-core run-to-completion, single-writer state, lock-free rings with VarHandle acquire/release | [ADR-0002](adr/0002-shard-per-core-threading.md) |
| Time | One `nanoTime()` per loop iteration, cached epoch clock | [Core Runtime](05-core-runtime.md#clocks-and-timestamps) |
| Persistence | Mapped journal, buffer-copy append, intrinsic CRC32C, ahead-of-time segment mapping | [Persistence](09-persistence-and-recovery.md#journal-format-default-store) |
| Observability | Binary records to SPSC rings, deferred formatting, off-heap counters | [Observability](15-observability-and-metrics.md) |
| I/O | Zero-GC selector or busy-poll, write coalescing, Onload | [Transport](11-transport-and-io.md) |
| Binary stack | SBE fixed offsets, FIXP minimal headers | [Binary Stack](10-binary-stack-sbe-sofh-fixp.md) |
| JVM | Fixed heap with `AlwaysPreTouch`, safepoint logging, no periodic guaranteed safepoints, any collector (none should run) | [Core Runtime](05-core-runtime.md#cpu-placement-and-jvm-settings) |

## Benchmark suite

```
bench/                        (JMH, per module: src/jmh/java)
├── core/            decimal, timestamps, SWAR helpers, rings, pools, CRC32C, Bytes (VarHandle vs FFM)
├── codec/           decode/encode per message type × size × validation level × scanner (SWAR / Vector)
├── sbe/             SBE encode/decode, SOFH framing
├── session/         FSM throughput (events/s), resend generation, gap handling
└── store/           journal append, recovery time vs journal size
tools/tfxbench/      end-to-end harness over real sockets
    ├── client-latency     application-to-wire (Coreware-compatible methodology)
    ├── server-throughput  single session, loopback, 1 M messages
    ├── rtt                ping-pong between two engines
    ├── fanout             N sessions per shard, scaling with shards
    ├── resend-storm       large gap recovery under load
    └── soak               long steady-state run with GC / allocation accounting
```

JMH runs with `-prof gc` (allocation rate per operation must read **0 B/op** for every tracked hot-path benchmark) and, on Linux, `-prof perfnorm` for per-operation hardware counters.

### Cross-engine comparison

`bench/compare/` runs the **same scenario** in the same harness on:

| Engine | Why |
|---|---|
| QuickFIX/J | The engine TuringFix aims to replace (G2: ≥ 10× better) |
| Artio | Zero-GC Java reference point |
| Philadelphia | Lean zero-allocation Java engine |
| QuickFIX C++ (optional) | Cross-language anchor to published C++ results |

- Scenario: NewOrderSingle with a 2-entry repeating group, validation **on**, 1 M messages, after a fixed warm-up for every engine.
- Client latency: `nanoTime()` before the engine's send API → after the channel write returns (application-to-wire).
- Server throughput: a single loopback session; rate measured from the first to the last message.
- Results are published as full percentile tables (p50 … p99.99, max), GC counts, allocation rate per message, and raw `.hgrm` files, with the exact hardware, kernel, JDK build, JVM flags and tuning.

## Methodology

Benchmarks are only as good as their methodology. Rules:

1. **Disclosure** in every report: CPU model and microcode, frequency policy, kernel, NIC, BIOS settings (C-states, turbo, SMT), JDK vendor and build, complete JVM flags, collector.
2. **Isolation:** `isolcpus`/`nohz_full`/`rcu_nocbs` on benchmark cores, IRQ affinity away from them, fixed CPU frequency (stated), SMT off for latency runs.
3. **JIT warm-up** (≥ 200 k messages, or until JFR reports the tracked methods compiled at tier 4) excluded from results. Steady-state runs of ≥ 1 M samples. JMH: ≥ 5 forks × 10 warm-up and 10 measurement iterations.
4. **Coordinated omission correction:** load generators send on a fixed schedule and measure from the *intended* send time, so stalls (including any GC or safepoint) are not hidden (Gil Tene's guidance; HdrHistogram's `recordValueWithExpectedInterval`).
5. **Distributions, not averages:** report p50, p90, p99, p99.9, p99.99 and max, plus histograms. Averages are never quoted alone.
6. **GC and safepoint evidence:** every e2e run records GC counts and safepoint totals (`-Xlog:gc*,safepoint*`). A run with a GC event in steady state is reported as such, not discarded.
7. **Repetition:** each configuration runs ≥ 5 times (fresh JVMs). Report the median run and the spread. Any run differing by > 10% is investigated.
8. **Same harness and JVM flags for every Java engine** in comparisons. No vendor-supplied numbers are mixed into TuringFix tables.

## Regression gates (NFR-TST-03)

- A dedicated, isolated CI runner executes the JMH suites for `core`, `codec`, `sbe` and `session` on every labelled PR and nightly on `main`.
- Each tracked benchmark's score is compared with a rolling baseline. A regression > 5% (beyond the JMH error margin) fails the job, unless the PR carries an approved `perf-accepted` label with a justification.
- **Allocation gate:** any tracked hot-path benchmark reporting more than 0 B/op (`-prof gc`) fails, with no tolerance.
- e2e latency suites run nightly on lab hardware. Trends are charted and published with each release.

## Profiling toolkit

async-profiler (CPU, allocation and wall-clock modes, with flame graphs), JDK Flight Recorder and JDK Mission Control, JITWatch for inlining and compilation analysis, `-XX:+PrintAssembly` (hsdis) for hot loops, `perf stat` / `perf c2c` for counters and false sharing, and `bpftrace` for kernel-side latency. Each optimisation PR includes before/after evidence from at least one of these.
