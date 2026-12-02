# Implementation Roadmap

> **Status:** draft v2 (Java rework, design commit 15)\
> **Satisfies:** delivery plan for G1–G8; traces every `M` requirement to a milestone

## Principles

- **Ten milestones, 5–6 commits each (~57 commits to 1.0).** Every commit builds, passes all tests (including the zero-GC checks for code that exists so far), keeps coverage at or above the gate, and does one thing.
- **Zero GC from the first line.** `AllocationGuard`, the Epsilon-GC test task and the ArchUnit `@HotPath` rules arrive in M1, before any hot-path code exists. Allocation is never "optimised away later".
- **Vertical before horizontal.** By the end of M5 a real FIX 4.4 session runs end to end over TCP, and interoperates with QuickFIX/J, even though persistence and the binary stack come later.
- **Tests land with code**, in the same commit. Conformance scenarios land before or with the behaviour they verify.
- **Measure early.** JMH benchmarks start in M1; the end-to-end harness exists from M5; comparisons and published metrics close the roadmap in M10.
- **Size target ≈ 40K lines** (hand-written main code, tests, tools, benchmarks and examples; generated code excluded). If the codebase lands below 40K at M10, the reserve features at the end of this page fill the gap.

## Milestones overview

```mermaid
flowchart TB
    subgraph F["Foundation"]
      direction LR
      M1["M1 · Core runtime + zero-GC harness<br/>6 commits"] --> M2["M2 · Tagvalue codec<br/>6 commits"] --> M3["M3 · Dictionaries + codegen<br/>6 commits"]
    end
    subgraph P["Protocol"]
      direction LR
      M4["M4 · FIX session layer<br/>6 commits"] --> M5["M5 · Engine, transport, API<br/>6 commits"] --> M6["M6 · Persistence + logging<br/>5 commits"] --> M7["M7 · SBE / SOFH / FIXP<br/>6 commits"]
    end
    subgraph R["Product"]
      direction LR
      M8["M8 · TLS + hardening<br/>5 commits"] --> M9["M9 · Observability, tools, QFJ shim<br/>5 commits"] --> M10["M10 · Performance + 1.0<br/>6 commits"]
    end
    M3 --> M4
    M7 --> M8
```

| Milestone | Theme | Commits | Est. lines (main / tests / tools+bench) | Cumulative |
|---|---|---|---|---|
| M1 | Foundation, core runtime, zero-GC harness | 6 | 2,200 / 1,600 / 300 | 4.1K |
| M2 | Tagvalue codec core | 6 | 2,000 / 1,800 / 300 | 8.2K |
| M3 | Dictionaries, IR, code generation (Gradle plugin) | 6 | 2,600 / 1,700 / 400 | 12.9K |
| M4 | FIX session layer (sans-I/O) | 6 | 2,200 / 2,600 / 100 | 17.8K |
| M5 | Engine runtime, NIO transport, configuration, API | 6 | 2,800 / 2,000 / 700 | 23.3K |
| M6 | Persistence and logging | 5 | 1,800 / 1,500 / 500 | 27.1K |
| M7 | Binary stack: SOFH, SBE, FIXP | 6 | 2,300 / 2,000 / 400 | 31.8K |
| M8 | TLS, hardening and transport options | 5 | 1,300 / 1,100 / 300 | 34.5K |
| M9 | Observability, admin, tools, QuickFIX/J shim, examples | 5 | 1,800 / 900 / 1,500 | 38.7K |
| M10 | Performance, conformance completion, 1.0 hardening | 6 | 500 / 1,500 / 1,500 | **42.2K** |
| | **Total** | **57** | **19.5K / 16.7K / 6.0K** | **≈ 42K** |

Estimates are planning numbers. Actual counts are tracked per milestone with a `loc` Gradle task (cloc-based, excluding generated code) and compared with this table at each milestone exit.

---

## M1 — Foundation, core runtime and zero-GC harness

**Goal:** a buildable, tested, benchmarked multi-module project with the primitives everything else uses, and with zero-GC enforcement in place before any hot-path code.
**Requirements:** NFR-POR-01, NFR-MNT-01..03, NFR-DET-01..02 (tooling), NFR-TST-02

| # | Commit |
|---|---|
| 1.1 | Gradle multi-module skeleton (Kotlin DSL), `build-logic` conventions, version catalog + dependency verification, Java 21 toolchain, JPMS `module-info`s, Spotless, Error Prone; GitHub Actions matrix (JDK 21/25/latest × Linux, plus Windows and macOS) |
| 1.2 | Zero-GC harness: `AllocationGuard`, `epsilonTest` Gradle task, `@HotPath` annotation and ArchUnit rules, `@Requirement` traceability annotation and report task; JUnit 5, jqwik, AssertJ wiring |
| 1.3 | `Bytes` off-heap abstraction: Java 21 VarHandle implementation + Java 22 FFM implementation in a multi-release JAR; `AsciiView`, `MutableAsciiBuffer`; equivalence property tests across both implementations |
| 1.4 | `Decimal` with exact parse/format; SWAR integer parsing and two-digit-LUT formatting; status codes and `ErrorInfo` |
| 1.5 | Clocks (`NanoClock`, calibrated `EpochNanoClock`, `CachedClock`, `ManualClock`); allocation-free UTCTimestamp parse/format (s/ms/µs/ns); `ObjectPool`; primitive collections |
| 1.6 | Lock-free `SpscRing`, `MpscRing`, `ControlRing` over `Bytes` with jcstress tests; JMH plugin wiring and first benchmarks (with `-prof gc` showing 0 B/op) |

**Exit criteria:** CI green on all JDKs and OSes; core coverage ≥ 90/80; every core benchmark at 0 B/op; the first baseline is recorded.

## M2 — Tagvalue codec core

**Goal:** frame, tokenize, read and write tagvalue messages without a dictionary, at target speed and with zero allocation.
**Requirements:** FR-COD-01, -02, -04, -06, -07, -08, -09; NFR-LAT-01 (partial)

| # | Commit |
|---|---|
| 2.1 | Framer state machine (8/9/10), SWAR checksum, garbled-message handling, `MaxMessageSize`; fragmentation property tests |
| 2.2 | Reference (simple) tokenizer → `FieldIndex` primitive arrays; length-tag set and data-field skipping; malformed-input status codes |
| 2.3 | SWAR tokenizer with equivalence property tests against the reference; first Jazzer fuzz targets (framer, tokenizer) |
| 2.4 | `MessageView` (no-dictionary mode): header primitives, first-occurrence lookup, typed getters for every FIX datatype into reusable holders |
| 2.5 | `MessageWriter`: right-aligned header gap, incremental checksum, typed field writers; round-trip tests |
| 2.6 | Resend re-stamping (PossDup/OrigSendingTime); pretty printer (tools only); JMH codec benchmarks (by size, validation level and scanner) |

**Exit:** decode of a 200 B ExecutionReport (no validation) ≤ 180 ns; 0 B/op; fuzzers clean for 1 h.

## M3 — Dictionaries, IR and code generation

**Goal:** everything QuickFIX/J knows about FIX versions, plus Orchestra, flowing into validation and typed flyweights.
**Requirements:** FR-DIC-01..05, -07; FR-COD-03, -05; FR-API-05

| # | Commit |
|---|---|
| 3.1 | IR model and consistency validation; vendored QuickFIX/J dictionaries (FIX 4.0–5.0 SP2, FIXT 1.1) in `spec/` |
| 3.2 | QuickFIX-XML loader (StAX) with derived primitive indices; IR golden snapshots for every bundled version |
| 3.3 | Orchestra 1.0 loader (FIX Latest); cross-check against the QuickFIX-XML import; dialect overlay merger |
| 3.4 | Code generator: tag constants, enums, decoders, group decoders, encoders, dispatcher; `io.turingfix.codegen` Gradle plugin; generated-code compile tests |
| 3.5 | Structurer (groups, nested groups, `int[]` hash index) + table-driven validator with all QuickFIX/J validation settings and SessionRejectReason mapping |
| 3.6 | Runtime dictionary (`.tfxd`) + generated-vs-runtime equivalence property test; template generation; validation benchmarks |

**Exit:** all bundled dictionaries load, generate and validate; full decode + validate ≤ 250 ns (NFR-LAT-01 met); template encode ≤ 120 ns; 0 B/op.

## M4 — FIX session layer (sans-I/O)

**Goal:** a complete, provably correct FIX session state machine.
**Requirements:** FR-SES-01, -03..07, -09, -10, -12

| # | Commit |
|---|---|
| 4.1 | `SessionId`, `SessionState`, event model and array-backed `ActionSink`; YAML conformance scenario runner for the sans-I/O FSM |
| 4.2 | Logon/Logout flows (initiator and acceptor), CompID checks, HeartBtInt, EncryptMethod, authentication hooks; ISO 3531-3 logon/logout cases |
| 4.3 | Inbound sequence handling: gaps, too-low, PossDup/OrigSendingTime, SequenceReset (Reset and GapFill), off-heap hold queue, chunked ResendRequests |
| 4.4 | Outbound resend generation: gap-fill runs, PossDup resends, `toApp(possDup)` → DO_NOT_SEND, NextExpectedMsgSeqNum(789), ResetSeqNumFlag |
| 4.5 | Heartbeats, TestRequests, timeouts, latency check; version profiles (4.0–4.4, FIXT, LFIXT); Reject and BusinessMessageReject generation |
| 4.6 | Schedules (daily/weekly/`Weekdays`, time zones via precomputed transitions, DST, non-stop) + model checker for FSM invariants; session coverage ≥ 95/90 |

**Exit:** all mandatory ISO 3531-3 cases pass in sans-I/O mode; the model checker finds no invariant violation at depth 8; FSM paths at 0 B/op.

## M5 — Engine runtime, transport, configuration and API

**Goal:** real sessions over real sockets, configured like QuickFIX/J. **First end-to-end FIX 4.4 order flow, against QuickFIX/J.**
**Requirements:** FR-SES-02, -08, -11; FR-TRN-01, -02; FR-CFG-01..04; FR-API-01..03, -05; NFR-DET-05

| # | Commit |
|---|---|
| 5.1 | Settings parser (QuickFIX/J format + `TFX.` keys), substitution, full validation with precise errors; `Settings.builder()` |
| 5.2 | NIO transport: `SelectorPoller` (zero-GC `selectNow(Consumer)`), `BusyPollPoller`, connections with off-heap buffers, partial writes, write coalescing, back-pressure watermarks |
| 5.3 | Shard loop, idle strategies, timing wheel; service thread; control rings; initiator connect/failover/reconnect via the service thread |
| 5.4 | Acceptor listener, Logon peek and channel hand-over to shards, dynamic session templates |
| 5.5 | `Application` API, `Session` handle, dispatch, encoders and templates, cross-thread `send` via MPSC; `Engine` lifecycle and `warmUp()` |
| 5.6 | QuickFIX `.def` acceptance-suite runner over loopback; ISO 3531-3 scripts in live mode; in-JVM QuickFIX/J interop tests; first e2e benchmark and first Epsilon-GC engine run |

**Exit:** tradeclient ↔ executor exchange orders over TCP and interoperate with QuickFIX/J; acceptance suite ≥ 90% passing (remaining gaps tracked); engine runs under Epsilon GC.

## M6 — Persistence and logging

**Goal:** crash-safe sessions and production logs, still garbage-free.
**Requirements:** FR-STO-01..05; FR-OBS-01; NFR-REL-01

| # | Commit |
|---|---|
| 6.1 | `MessageStore` interface, `NoopStore`, `MemoryStore`; store contract test suite |
| 6.2 | Journal: state page, mapped segment files (`FileChannel.map` / FFM), record format with intrinsic CRC32C, dense index, ahead-of-time segment mapping |
| 6.3 | Recovery (checkpoint scan, torn-tail truncation, index rebuild), durability modes (async/sync/group), archiving and retention; `destroyForcibly()` crash tests |
| 6.4 | Binary async logger (SPSC → service thread), deferred-format event log, QuickFIX/J-compatible text logs, SLF4J bridge (service thread only), password masking |
| 6.5 | `tfxlog` (journal and log decode, filter, follow, verify); acceptance suite at 100% |

**Exit:** randomised crash tests (1,000 iterations) pass; journal append ≤ 80 ns for 200 B at 0 B/op; full acceptance suite green.

## M7 — Binary stack: SOFH, SBE, FIXP

**Goal:** the standards-based "smaller and faster" path, from the same schema.
**Requirements:** FR-BIN-01..03, -05; FR-DIC-06

| # | Commit |
|---|---|
| 7.1 | SOFH framer (configurable venue variants) + mixed-encoding streams; fuzz target |
| 7.2 | SBE runtime: message header, groups, var-data, schema-extension semantics; SBE XML schema loader; reference-schema conformance tests |
| 7.3 | SBE code generation: schema derivation from IR (+ layout overlay), flyweight encoders/decoders, wire-agnostic message interfaces |
| 7.4 | FIXP sans-I/O state machine: Negotiate/Establish, Sequence, flows (Recoverable, Idempotent, Unsequenced, None), Retransmit, NotApplied, Terminate; scenario suite |
| 7.5 | FIXP engine integration: journal for recoverable flows, UUID session state, re-establish across connections; `TFX.Protocol=FIXP-SBE` |
| 7.6 | Dual-stack example and tests (same handler over both stacks); SBE/FIXP benchmarks and wire-size report |

**Exit:** SBE decode ≤ 40 ns at 0 B/op; FIXP scenario suite green; dual-stack example passes on both wires.

## M8 — TLS, hardening and transport options

**Goal:** production-grade TLS, hardening, and the remaining transport options.
**Requirements:** FR-TRN-03..04; NFR-SEC-01..03; FR-SES-10 (helpers)

| # | Commit |
|---|---|
| 8.1 | FIXS via `SSLEngine`: handshake on the service thread, pre-sized buffers, mutual TLS, identity binding, QuickFIX/J SSL key mapping |
| 8.2 | TLS allocation audit per JDK and cipher (AllocationGuard + Epsilon), TLS interop with QuickFIX/J, documented TLS-offload deployment |
| 8.3 | Blocking poller, Windows and macOS transport hardening, Onload benchmark profile |
| 8.4 | Hardening limits (fields, depth, NumInGroup, admin rate limits, unauthenticated connection caps), IP allowlists, secret substitution; fuzz targets for settings and dictionaries |
| 8.5 | `SECURITY.md`, CycloneDX SBOM generation, signed artefacts, dependency vulnerability scanning in CI |

**Exit:** TLS sessions interoperate with QuickFIX/J; all fuzz targets clean for 24 h; the TLS allocation profile is documented.

## M9 — Observability, admin, tools, QuickFIX/J shim and examples

**Goal:** operable in production, easy to adopt.
**Requirements:** FR-OBS-02..05; FR-API-04; FR-COD-10; G7, G8

| # | Commit |
|---|---|
| 9.1 | Off-heap counters (optionally file-mapped), Prometheus exporter, JMX MBeans |
| 9.2 | Histograms (in-house + optional HdrHistogram module), sampling, double-buffered merge; JFR custom events and the zero-GC violation monitor |
| 9.3 | Admin protocol + `tfxadmin` CLI (sessions, logon/logout, reset, set-seq, stat, latency, config check) |
| 9.4 | `tfxsim` scriptable simulator; examples: tradeclient, executor, ordermatch, latency-probe |
| 9.5 | QuickFIX/J compat shim (`quickfix.Application` bridge, `TfxInitiator`/`TfxAcceptor`, `MessageCracker` support) + Banzai/Executor running on it |

**Exit:** the operations runbook is exercised end to end; QuickFIX/J example apps pass their scenarios on the shim.

## M10 — Performance, conformance completion and 1.0 hardening

**Goal:** prove every claim with published metrics and reports; ship 1.0.
**Requirements:** G2, G3, G5, G6; NFR-LAT-02..03, NFR-THR-01..02, NFR-DET-04, NFR-REL-03, NFR-TST-01, -03

| # | Commit |
|---|---|
| 10.1 | `bench/compare` adapters for QuickFIX/J, Artio and Philadelphia (+ optional QuickFIX C++); Coreware-compatible scenarios; reproducible lab scripts |
| 10.2 | Profile-driven optimisation pass (codec, journal, shard loop) with JITWatch/async-profiler evidence; optional Vector API scanner module |
| 10.3 | Full interop suite (QuickFIX/J current and previous, Artio) in nightly CI; FIXP cross-check |
| 10.4 | Soak and chaos suite (72 h) with GC/allocation accounting, leak and drift checks; coverage push to all module gates |
| 10.5 | Benchmark and allocation regression gates on the dedicated runner; performance report generation (`docs/reports/`) with full histograms and GC counts |
| 10.6 | 1.0 release: conformance report, benchmark report, traceability report (all `M` requirements green), Javadoc, CHANGELOG, Maven Central publishing |

**Exit (= 1.0):** every success metric in [Vision and Goals](../01-vision-and-goals.md#success-metrics) is met, or revised by an ADR with measurements; zero GC events in the 1-hour steady-state run; all `M` requirements have passing tests; reports are published.

---

## Metrics delivered at the end (M10)

| Report | Contents |
|---|---|
| Performance report | JMH codec, SBE, session and store results; e2e p50–p99.99/max; cross-engine tables vs QuickFIX/J, Artio and Philadelphia; GC counts and allocation per message; hardware and JVM disclosure; raw `.hgrm` |
| Zero-GC report | Allocation per message for every hot path on each supported JDK; Epsilon-GC run results; 1-hour and 72-hour soak GC counts |
| Conformance report | Each ISO 3531-3 case, each QuickFIX `.def` scenario, each FIXP scenario: pass / not applicable (with reason) |
| Coverage report | JaCoCo line/branch per module vs gates; PIT mutation score (session, tagvalue) |
| Traceability report | Requirement → design section → module → tests → status |
| Size report | Lines of code per module (main/tests/tools), compared with this plan |

## Reserve features (used if the codebase is below ~40K at M10, else post-1.0)

Ranked by value. Each is roughly one milestone-sized chunk (2–4K lines):

1. **Native pollers via FFM (Java 22+):** io_uring and TCPDirect downcalls, keeping the zero-GC model.
2. **Venue profile: CME iLink 3** (FIXP variant, HMAC credentials, SBE schemas) with a simulator.
3. **External store adapter** (JDBC, asynchronous via the adapter thread), for QuickFIX/J `JdbcStore` users.
4. **FAST 1.1 decoder** for legacy market-data feeds.
5. **Orchestra rules engine:** enforce Score DSL conditional-presence rules at runtime (optional validation level).
6. **FIXP multicast** (recoverable publish) for internal market-data distribution.
7. **Proxy support** (SOCKS/HTTP CONNECT) for initiators, as in QuickFIX/J.
8. **Hot reload** of the session list and selected settings.
9. **GraalVM native-image** packaging for tools and the engine.
