# Implementation Roadmap

> **Status:** draft v1 (design commit 8)\
> **Satisfies:** delivery plan for G1–G8; traces every `M` requirement to a milestone

## Principles

- **Ten milestones, 5–6 commits each (~57 commits to 1.0).** Every commit builds, passes all tests, keeps coverage at or above the gate, and does one thing.
- **Vertical before horizontal.** By the end of M5 a real FIX 4.4 session runs end to end over TCP, even though persistence and the binary stack come later.
- **Tests land with code**, in the same commit. Conformance scenarios land before or with the behaviour they verify.
- **Measure early.** Micro-benchmarks start in M1; the end-to-end harness exists from M5; comparisons and published metrics close the roadmap in M10.
- **Size target ≈ 40K lines** (hand-written source, tests, tools, benchmarks and examples; generated code excluded). If the codebase lands below 40K at M10, the reserve features at the end of this page fill the gap.

## Milestones overview

```mermaid
flowchart TB
    subgraph F["Foundation"]
      direction LR
      M1["M1 · Core runtime<br/>6 commits"] --> M2["M2 · Tagvalue codec<br/>6 commits"] --> M3["M3 · Dictionaries + codegen<br/>6 commits"]
    end
    subgraph P["Protocol"]
      direction LR
      M4["M4 · FIX session layer<br/>6 commits"] --> M5["M5 · Engine, transport, API<br/>6 commits"] --> M6["M6 · Persistence + logging<br/>5 commits"] --> M7["M7 · SBE / SOFH / FIXP<br/>6 commits"]
    end
    subgraph R["Product"]
      direction LR
      M8["M8 · Security + transports<br/>5 commits"] --> M9["M9 · Observability, tools, compat<br/>5 commits"] --> M10["M10 · Performance + 1.0<br/>6 commits"]
    end
    M3 --> M4
    M7 --> M8
```

| Milestone | Theme | Commits | Est. lines (src / tests / tools+bench) | Cumulative |
|---|---|---|---|---|
| M1 | Foundation and core runtime | 6 | 2,000 / 1,500 / 300 | 3.8K |
| M2 | Tagvalue codec core | 6 | 2,000 / 1,800 / 300 | 7.9K |
| M3 | Dictionaries, IR and code generation | 6 | 2,400 / 1,800 / 600 | 12.7K |
| M4 | FIX session layer (sans-I/O) | 6 | 2,300 / 2,600 / 100 | 17.7K |
| M5 | Engine runtime, transport, configuration, API | 6 | 2,800 / 2,000 / 800 | 23.3K |
| M6 | Persistence and logging | 5 | 1,800 / 1,500 / 500 | 27.1K |
| M7 | Binary stack: SOFH, SBE, FIXP | 6 | 2,300 / 2,000 / 400 | 31.8K |
| M8 | Security and advanced transports | 5 | 1,500 / 1,000 / 300 | 34.6K |
| M9 | Observability, admin, tools, QuickFIX shim, examples | 5 | 1,600 / 900 / 1,600 | 38.7K |
| M10 | Performance, conformance completion, 1.0 hardening | 6 | 600 / 1,400 / 1,500 | **42.2K** |
| | **Total** | **57** | **19.3K / 16.5K / 6.4K** | **≈ 42K** |

Estimates are planning numbers. Actual counts are tracked per milestone with `tools/loc` (cloc-based, excluding generated and vendored code) and compared with this table at each milestone exit.

---

## M1 — Foundation and core runtime

**Goal:** a buildable, tested, benchmarked skeleton with the primitives everything else uses.
**Requirements:** NFR-POR-01, NFR-MNT-01..03, NFR-DET-01 (tooling), NFR-TST-02

| # | Commit |
|---|---|
| 1.1 | CMake project, presets (dev/release/asan/ubsan/tsan/coverage), warnings-as-errors, clang-format/tidy configs, GitHub Actions build + test matrix (Linux GCC/Clang, Windows MSVC) |
| 1.2 | `Expected<T, Error>`, error categories, `TFX_ASSERT`; allocation-tracking hook and `TFX_ASSERT_NO_ALLOC`; GoogleTest wiring and the `TFX_REQ` traceability macro |
| 1.3 | `Decimal`/`Decimal128` with exact parse/format and property tests; SWAR integer parsing and two-digit-LUT formatting |
| 1.4 | Clocks: TSC calibration, `MonoClock`, `WallClock`, `CachedClock`, `ManualClock`; UTCTimestamp parse/format with cached prefix (s/ms/µs/ns) |
| 1.5 | Memory: `Arena`, `FixedPool`, `SlabPool`, `InlineVector`; mirrored ring buffer (Linux) with compaction fallback (Windows) |
| 1.6 | Lock-free `SpscRing`, `MpscRing`, `SpscByteRing` with TSan stress tests; Google Benchmark harness + first micro-benchmarks; CPU feature detection (AVX2/AVX-512/NEON) |

**Exit criteria:** CI green on all platforms; core coverage ≥ 90/80; micro-benchmarks recorded as the first baseline.

## M2 — Tagvalue codec core

**Goal:** frame, tokenize, read and write tagvalue messages without a dictionary, at target speed.
**Requirements:** FR-COD-01, -02, -04, -06, -07, -08, -09; NFR-LAT-01 (partial)

| # | Commit |
|---|---|
| 2.1 | Framer state machine (8/9/10), SIMD checksum, garbled-message handling, `MaxMessageSize`; fragmentation property tests |
| 2.2 | Scalar tokenizer → `FieldRef` array; length-tag set and data-field skipping; malformed-input errors |
| 2.3 | SIMD tokenizer (AVX2, AVX-512, NEON) with runtime dispatch; scalar-equivalence property tests; first fuzz targets (framer, tokenizer) |
| 2.4 | `MessageView` (no-dictionary mode): header slot extraction, first-occurrence lookup, typed getters for every FIX datatype |
| 2.5 | `MessageWriter`: right-aligned header gap, incremental checksum, typed field writers; round-trip tests |
| 2.6 | Resend re-stamping (PossDup/OrigSendingTime); pretty printer; codec benchmarks (decode/encode, by size and SIMD flavour) |

**Exit:** decode of a 200 B ExecutionReport (no validation) ≤ 100 ns on the reference machine; zero allocations; fuzzers clean for 1 h.

## M3 — Dictionaries, IR and code generation

**Goal:** everything QuickFIX knows about FIX versions, plus Orchestra, flowing into validation and typed APIs.
**Requirements:** FR-DIC-01..05, -07; FR-COD-03, -05; FR-API-05

| # | Commit |
|---|---|
| 3.1 | IR data model + validation of IR consistency; vendored QuickFIX dictionaries (FIX 4.0–5.0 SP2, FIXT 1.1) in `spec/` |
| 3.2 | QuickFIX-XML loader (pugixml) with derived indices; IR golden snapshots for every bundled version |
| 3.3 | Orchestra 1.0 loader (FIX Latest); cross-check against the QuickFIX import; dialect overlay merger |
| 3.4 | `tfxgen`: field tags, traits, enums, typed views, group views, builders, dispatcher; CMake `tfx_generate()`; generated-code compile tests |
| 3.5 | Structurer (groups, nested groups, top-level hash index) + table-driven validator with all QuickFIX validation settings and SessionRejectReason mapping |
| 3.6 | Runtime dictionary (`.tfxd`) + generated-vs-runtime equivalence property test; templates (`…Template`) generation; validation benchmarks |

**Exit:** all bundled dictionaries load, generate and validate; full decode + validate ≤ 150 ns (NFR-LAT-01 met); encode from template ≤ 80 ns.

## M4 — FIX session layer (sans-I/O)

**Goal:** a complete, provably correct FIX session state machine.
**Requirements:** FR-SES-01, -03..07, -09, -10, -12

| # | Commit |
|---|---|
| 4.1 | `SessionId`, `SessionState`, event/action model, `ActionSink`; conformance scenario runner (YAML) for the sans-I/O FSM |
| 4.2 | Logon/Logout flows (initiator and acceptor), CompID checks, HeartBtInt, EncryptMethod, authentication hooks; ISO 3531-3 logon/logout cases |
| 4.3 | Inbound sequence handling: gaps, too-low, PossDup/OrigSendingTime, SequenceReset (Reset and GapFill), hold queue, chunked ResendRequests |
| 4.4 | Outbound resend generation: gap-fill runs, PossDup resends, `to_app(PossDup)` → DoNotSend, NextExpectedMsgSeqNum(789), ResetSeqNumFlag |
| 4.5 | Heartbeats, TestRequests, timeouts, latency check; version profiles (4.0–4.4, FIXT, LFIXT); Reject and BusinessMessageReject generation |
| 4.6 | Schedules (daily/weekly, time zones, DST, non-stop) + model checker for FSM invariants; session coverage ≥ 95/90 |

**Exit:** all mandatory ISO 3531-3 cases pass in sans-I/O mode; model checker finds no invariant violation at depth 8.

## M5 — Engine runtime, transport, configuration and API

**Goal:** real sessions over real sockets, configured like QuickFIX. **First end-to-end FIX 4.4 order flow.**
**Requirements:** FR-SES-02, -08, -11; FR-TRN-01, -02 (Linux); FR-CFG-01..04; FR-API-01..03, -05

| # | Commit |
|---|---|
| 5.1 | Settings parser (QuickFIX format + `TFX.` keys), substitution, full validation with precise errors; `SettingsBuilder` |
| 5.2 | Epoll reactor, connections with mirrored recv/send rings, partial writes, write coalescing, back-pressure watermarks |
| 5.3 | Shard loop, idle strategies, timing wheel, CPU pinning; service thread; control rings; initiator connect/failover/reconnect via the service thread |
| 5.4 | Acceptor listener, Logon peek and socket hand-over to shards, dynamic session templates |
| 5.5 | `Application` API, `Session` handle, inbound dispatch, outbound builders and templates, cross-thread `send` via MPSC; `Engine` lifecycle |
| 5.6 | QuickFIX `.def` acceptance-suite runner over loopback; ISO 3531-3 scripts in live mode; first e2e benchmark (`client_latency`, `server_throughput`) |

**Exit:** tradeclient ↔ executor exchange orders over TCP; acceptance suite ≥ 90% passing (remaining gaps tracked); first e2e numbers published internally.

## M6 — Persistence and logging

**Goal:** crash-safe sessions and production logs.
**Requirements:** FR-STO-01..05; FR-OBS-01; NFR-REL-01

| # | Commit |
|---|---|
| 6.1 | `MessageStore` interface, `NullStore`, `MemoryStore`; store contract test suite |
| 6.2 | Journal: state page, segment files, record format with CRC32C, dense index, ahead-of-time segment mapping |
| 6.3 | Recovery (checkpoint scan, torn-tail truncation, index rebuild), durability modes (async/sync/group), archiving and retention; kill -9 crash tests |
| 6.4 | Binary async logger (SPSC → service thread), deferred-format event log, QuickFIX-compatible text logs, password masking |
| 6.5 | `tfxlog` (journal and log decode, filter, follow, verify); acceptance suite at 100% |

**Exit:** randomised crash tests (1,000 iterations) pass; journal append ≤ 60 ns for 200 B; full acceptance suite green.

## M7 — Binary stack: SOFH, SBE, FIXP

**Goal:** the standards-based "smaller and faster" path, from the same schema.
**Requirements:** FR-BIN-01..03, -05; FR-DIC-06

| # | Commit |
|---|---|
| 7.1 | SOFH framer (configurable venue variants) + mixed-encoding streams; fuzz target |
| 7.2 | SBE runtime: message header, groups, var-data, schema-extension semantics; SBE XML schema loader; reference-schema conformance tests |
| 7.3 | `tfxgen` SBE: schema derivation from IR (+ layout overlay), flyweight encoders/decoders, wire-agnostic facade concept |
| 7.4 | FIXP sans-I/O state machine: Negotiate/Establish, Sequence, flows (Recoverable, Idempotent, Unsequenced, None), Retransmit, NotApplied, Terminate; scenario suite |
| 7.5 | FIXP engine integration: journal for recoverable flows, UUID session state, re-establish across connections; `TFX.Protocol=FIXP-SBE` |
| 7.6 | Dual-stack example and tests (same handler over both stacks); SBE/FIXP benchmarks and wire-size report |

**Exit:** SBE decode ≤ 25 ns; FIXP scenario suite green; dual-stack example passes on both wires.

## M8 — Security and advanced transports

**Goal:** production-grade TLS, hardening and the fast transports.
**Requirements:** FR-TRN-03..05; NFR-SEC-01..03; FR-SES-10 (helpers)

| # | Commit |
|---|---|
| 8.1 | FIXS via OpenSSL 3: handshake on the service thread, mutual TLS, identity binding, QuickFIX SSL key mapping |
| 8.2 | kTLS hand-off on Linux with OpenSSL fallback; TLS interop tests against QuickFIX/J |
| 8.3 | Busy-poll backend; io_uring backend (optional build); WSAPoll backend completion for Windows |
| 8.4 | Hardening limits (fields, depth, NumInGroup, admin rate limits, unauthenticated connection caps), IP allowlists, secret substitution; fuzz targets for settings and dictionaries |
| 8.5 | TCPDirect backend (optional build) + Onload benchmark profile; `SECURITY.md`; SBOM generation |

**Exit:** TLS sessions interoperate with QuickFIX/J; all fuzz targets clean for 24 h; kernel-bypass e2e results recorded.

## M9 — Observability, admin, tools, QuickFIX shim and examples

**Goal:** operable in production, easy to adopt.
**Requirements:** FR-OBS-02..05; FR-API-04; FR-COD-10; G7, G8

| # | Commit |
|---|---|
| 9.1 | Metrics registry (per-session/per-shard), Prometheus exporter, JSON snapshots |
| 9.2 | Latency histograms (HdrHistogram), sampling, double-buffered merge; callback-duration watchdog |
| 9.3 | Admin interface (JSON lines) + `tfxadmin` CLI (sessions, logon/logout, reset, set-seq, metrics, latency, config check) |
| 9.4 | `tfxsim` scriptable simulator; examples: tradeclient, executor, ordermatch, latency_probe |
| 9.5 | QuickFIX compat shim (`FIX::Application`, `FIX::Message`, `MessageCracker`, `SocketInitiator`, …) + a ported QuickFIX example app |

**Exit:** the operations runbook is exercised end to end; the ported QuickFIX example passes its scenarios.

## M10 — Performance, conformance completion and 1.0 hardening

**Goal:** prove every claim with published metrics and reports; ship 1.0.
**Requirements:** G2, G3, G5, G6; NFR-LAT-02..03, NFR-THR-01..02, NFR-REL-03, NFR-TST-01, -03

| # | Commit |
|---|---|
| 10.1 | `bench/compare` adapters for QuickFIX C++, Fix8 and llfix; Coreware-compatible scenarios; reproducible lab scripts |
| 10.2 | Optimisation pass driven by profiles (codec, journal, shard loop); PGO release build; instruction-count gates |
| 10.3 | Interop suite (Docker QuickFIX/J and QuickFIX C++), nightly CI; FIXP cross-check vs Artio (optional) |
| 10.4 | Soak and chaos suite (72 h), leak and drift checks; coverage push to all module gates |
| 10.5 | Benchmark regression gate on the dedicated runner; performance report generation (`docs/reports/`) with full histograms |
| 10.6 | 1.0 release: conformance report, benchmark report, traceability report (all `M` requirements green), API docs, CHANGELOG, packaging |

**Exit (= 1.0):** every success metric in [Vision and Goals](../01-vision-and-goals.md#success-metrics) is met, or revised by an ADR with measurements; all `M` requirements have passing tests; reports are published.

---

## Metrics delivered at the end (M10)

| Report | Contents |
|---|---|
| Performance report | Codec, SBE, session and e2e results; p50–p99.99/max; cross-engine tables vs QuickFIX/Fix8/llfix; hardware disclosure; raw `.hgrm` |
| Conformance report | Each ISO 3531-3 case, each QuickFIX `.def` scenario, each FIXP scenario: pass / not applicable (with reason) |
| Coverage report | Line/branch per module vs gates; mutation score (session, tagvalue) |
| Traceability report | Requirement → design section → module → tests → status |
| Size report | Lines of code per module (src/tests/tools), compared with this plan |

## Reserve features (used if the codebase is below ~40K at M10, else post-1.0)

Ranked by value. Each is roughly one milestone-sized chunk (2–4K lines):

1. **C ABI + Python bindings** (`tfx_c.h`, pybind/nanobind wheel) for research and test tooling.
2. **Venue profile: CME iLink 3** (FIXP variant, HMAC credentials, SBE schemas) with a simulator.
3. **External store adapter** (SQLite reference; PostgreSQL) via the async adapter thread.
4. **FAST 1.1 decoder** for legacy market-data feeds.
5. **Orchestra rules engine:** enforce Score DSL conditional-presence rules at runtime (optional validation level).
6. **FIXP multicast** (recoverable publish) for internal market-data distribution.
7. **Windows IOCP / RIO backend** for low-latency Windows deployments.
8. **Hot reload** of the session list and selected settings.
9. **FIXML / FIX JSON encoders** for post-trade and tooling.
