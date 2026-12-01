# Requirements

> **Status:** draft v1 (design commit 2)

## Requirement conventions

- Every requirement has a stable ID: `FR-<area>-NN` (functional) or `NFR-<area>-NN` (non-functional). IDs are never reused.
- **Priority** follows MoSCoW: **M** (must, for 1.0), **S** (should, for 1.0 if possible), **C** (could, post-1.0).
- **Milestone** refers to the [Implementation Roadmap](roadmap/implementation-roadmap.md) (M1–M10).
- Requirement keywords (MUST, SHOULD, MAY) follow RFC 2119.
- A requirement is "done" only when the test(s) named in the *Verification* column exist and pass in CI.

## Functional requirements

### Dictionaries and code generation (FR-DIC)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-DIC-01 | Load QuickFIX-format XML data dictionaries (FIX 4.0–4.4, FIX 5.0/SP1/SP2 application, FIXT 1.1 transport). | M | Load all bundled dictionaries; round-trip IR snapshot tests |
| FR-DIC-02 | Load FIX Orchestra 1.0 repositories (messages, components, groups, fields, code sets). | M | Import FIX Latest Orchestra file; compare IR with QuickFIX-XML import |
| FR-DIC-03 | Normalise both inputs into one internal representation (IR) with stable tag, message and enum identities. | M | IR golden files |
| FR-DIC-04 | Generate C++ field constants, enums, typed message views and builders from the IR (`tfxgen`). | M | Generated-code compile tests; codec tests use generated types |
| FR-DIC-05 | Support custom dialects: user-defined fields (tag ≥ 5000), custom messages, custom enum values, venue overrides. | M | Dialect fixture tests |
| FR-DIC-06 | Generate SBE message schemas from the IR for the binary stack, preserving FIX semantics (ids = tag numbers). | S | SBE schema validation against the SBE XSD |
| FR-DIC-07 | Provide a runtime (non-generated) dictionary for generic tools and dynamic validation. | M | Runtime vs generated validation equivalence tests |

### Tagvalue codec (FR-COD)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-COD-01 | Frame messages from a byte stream using BeginString(8), BodyLength(9) and CheckSum(10), and tolerate arbitrary TCP fragmentation. | M | Fragmentation property tests |
| FR-COD-02 | Parse into a zero-copy field index (tag → offset/length) without heap allocation. | M | Allocation-counting tests |
| FR-COD-03 | Correctly handle repeating groups (nested to any depth) using dictionary-driven delimiters. | M | Group fixture corpus, including nested groups |
| FR-COD-04 | Correctly handle `data`-type fields (length-prefixed, may contain SOH), e.g. RawData(96)/RawDataLength(95), XmlData(213). | M | Binary-payload fixtures |
| FR-COD-05 | Validate: required fields, value types, enumerations, field order (header/body/trailer), duplicate tags, group counts, checksum and body length, each configurable as QuickFIX does. | M | Validation matrix tests |
| FR-COD-06 | Serialise messages with correct BodyLength and CheckSum, supporting pre-built templates where only changed fields are rewritten. | M | Round-trip and template tests |
| FR-COD-07 | Support every FIX datatype: int, Length, SeqNum, NumInGroup, TagNum, DayOfMonth, float, Qty, Price, PriceOffset, Amt, Percentage, char, Boolean, String, MultipleCharValue, MultipleStringValue, Country, Currency, Exchange, MonthYear, UTCTimestamp, UTCTimeOnly, UTCDateOnly, LocalMktDate, LocalMktTime, TZTimeOnly, TZTimestamp, data, XMLData, Language, Pattern, Tenor, Reserved. | M | Per-type codec tests |
| FR-COD-08 | Represent prices and quantities as exact decimals (no binary floating point on the wire path). | M | Decimal round-trip property tests |
| FR-COD-09 | Timestamp precision configurable: seconds, milliseconds, microseconds, nanoseconds (picosecond parse tolerance). | M | Timestamp tests |
| FR-COD-10 | Provide human-readable rendering (pretty printer with field names) for logs and tools. | S | Golden output tests |

### Session layer (FR-SES)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-SES-01 | Implement the FIX session layer for BeginStrings FIX.4.0–FIX.4.4 and FIXT.1.1 (with ApplVerID / DefaultApplVerID). | M | ISO 3531-3 scenarios |
| FR-SES-02 | Act as initiator and acceptor; one process can host many sessions of both roles. | M | Multi-session integration tests |
| FR-SES-03 | Handle Logon(A), Heartbeat(0), TestRequest(1), ResendRequest(2), Reject(3), SequenceReset(4) (GapFill and Reset), Logout(5) exactly per the session specification. | M | ISO 3531-3 + acceptance suite |
| FR-SES-04 | Detect and handle sequence gaps, too-low sequence numbers, PossDupFlag(43)/OrigSendingTime(122) checks and PossResend(97). | M | ISO 3531-3 |
| FR-SES-05 | Support ResetSeqNumFlag(141), NextExpectedMsgSeqNum(789), ResetOnLogon/Logout/Disconnect, RefreshOnLogon. | M | Acceptance tests |
| FR-SES-06 | Support session schedules: daily and weekly windows, time zones, non-stop sessions, logon/logout times. | M | Schedule tests with simulated clock |
| FR-SES-07 | Enforce latency checks on SendingTime(52) (CheckLatency/MaxLatency). | M | Acceptance tests |
| FR-SES-08 | Reconnect initiators with configurable interval and failover across multiple host/port pairs. | M | Transport fault-injection tests |
| FR-SES-09 | Send BusinessMessageReject(j) for application-level rejects when configured. | M | Acceptance tests |
| FR-SES-10 | Support Logon authentication fields (Username(553), Password(554), NewPassword(925), EncryptedPassword fields) via an application hook. | M | API tests |
| FR-SES-11 | Support dynamic sessions on acceptors (session templates). | S | Integration tests |
| FR-SES-12 | Allow manual sequence-number management (set next sender/target) through the admin API. | M | Admin API tests |

### Binary stack (FR-BIN)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-BIN-01 | Frame messages with the Simple Open Framing Header (SOFH 1.0), including mixed encodings on one stream. | M | SOFH conformance tests |
| FR-BIN-02 | Encode and decode SBE 1.0 and 2.0 (RC2) messages from XML schemas: fixed blocks, repeating groups, var-data, schema extension rules. | M | SBE conformance tests against reference schemas |
| FR-BIN-03 | Implement FIXP 1.1 point-to-point over TCP: Negotiate, Establish, Sequence, Retransmit, Terminate; flow types Recoverable, Idempotent, Unsequenced, None. | M | FIXP scenario suite |
| FR-BIN-04 | Provide venue profiles for CME iLink 3 and B3 Binary EntryPoint style FIXP/SBE sessions. | C | Venue simulator tests |
| FR-BIN-05 | Allow the same application code to run over tagvalue/FIX session or SBE/FIXP by switching configuration only. | S | Dual-stack example app tests |
| FR-BIN-06 | Implement FIXP multicast (unsequenced/recoverable publish). | C | — |

### Persistence (FR-STO)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-STO-01 | Persist outbound messages and sequence numbers so that resends survive a process restart. | M | Crash-recovery tests (kill -9 mid-stream) |
| FR-STO-02 | Provide memory, memory-mapped journal (default) and null stores. | M | Store contract tests |
| FR-STO-03 | Persist asynchronously off the hot path with a bounded, configurable durability window; offer a synchronous mode. | M | Durability-mode tests |
| FR-STO-04 | Rebuild session state from the journal on start-up in O(messages since last checkpoint). | M | Recovery timing tests |
| FR-STO-05 | Support archive rotation per session day and a tool to export journals to readable FIX logs. | S | Tool tests |
| FR-STO-06 | Offer pluggable store backends through a stable interface (e.g. for database stores). | S | Interface tests with a test backend |

### Transport (FR-TRN)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-TRN-01 | TCP initiator and acceptor over IPv4 and IPv6 with configurable socket options (TCP_NODELAY, buffer sizes, CPU affinity). | M | Integration tests |
| FR-TRN-02 | Linux: epoll and busy-poll backends. Windows: a portable backend sufficient for development and functional use. | M | CI on both OSes |
| FR-TRN-03 | TLS 1.2/1.3 (FIXS) for initiators and acceptors, including mutual TLS. | M | TLS interop tests |
| FR-TRN-04 | Work unmodified under Solarflare Onload; optional TCPDirect / ef_vi backend behind a build flag. | S | Lab benchmark job |
| FR-TRN-05 | Optional io_uring backend on Linux. | C | — |

### Configuration (FR-CFG)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-CFG-01 | Read QuickFIX-style settings files ([DEFAULT] and [SESSION] sections) with the same key names and semantics. | M | Parse every QuickFIX example config |
| FR-CFG-02 | Validate configuration at start-up with precise error messages (unknown keys, bad values, conflicting options). | M | Negative config tests |
| FR-CFG-03 | Configure programmatically (builder API) without files. | M | API tests |
| FR-CFG-04 | TuringFix-specific keys live in a `TFX.` namespace so QuickFIX files stay valid. | M | Config tests |

### Application API (FR-API)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-API-01 | Callbacks equivalent to QuickFIX's `Application`: onCreate, onLogon, onLogout, toAdmin, fromAdmin, toApp, fromApp. | M | API tests |
| FR-API-02 | Inbound messages delivered as zero-copy views; typed generated views for each message type. | M | Allocation tests |
| FR-API-03 | Thread-safe send from any thread via a lock-free hand-off; fastest path when sending from the session's own thread. | M | Concurrency tests (TSan) |
| FR-API-04 | Source-level QuickFIX migration shim (`turingfix/compat/quickfix.hpp`) covering common usage. | S | Ported example apps |
| FR-API-05 | Message cracker / dispatcher by MsgType generated from the dictionary. | M | Generated dispatch tests |

### Observability (FR-OBS)

| ID | Requirement | Pri | Verification |
|---|---|---|---|
| FR-OBS-01 | Binary asynchronous message and event logging with a decoder tool producing QuickFIX-compatible text logs. | M | Log round-trip tests |
| FR-OBS-02 | Counters and gauges per session (messages, bytes, resends, rejects, gaps, heartbeats, queue depths). | M | Metrics tests |
| FR-OBS-03 | Latency histograms (HdrHistogram) for decode, application, encode and wire stages. | M | Benchmark harness |
| FR-OBS-04 | Admin interface: list sessions, state, sequence numbers; logon, logout, reset, set sequence numbers. | M | Admin API tests |
| FR-OBS-05 | Export metrics in Prometheus text format from a non-hot-path thread. | S | Integration test |

## Non-functional requirements

### Latency and throughput (NFR-LAT, NFR-THR)

| ID | Requirement | Pri |
|---|---|---|
| NFR-LAT-01 | Tagvalue decode of a ~200-byte ExecutionReport ≤ 150 ns on the reference machine. | M |
| NFR-LAT-02 | Application-to-wire p50 ≤ 1.5 µs, p99 ≤ 4 µs on kernel TCP; ≤ 500 ns / ≤ 2 µs with kernel bypass. | M |
| NFR-LAT-03 | p99.9 ≤ 3 × p50 in steady state at 50% of maximum throughput. | S |
| NFR-THR-01 | ≥ 1 M messages/s on one session over loopback; throughput scales linearly with threads across independent sessions. | M |
| NFR-THR-02 | Support ≥ 1,000 concurrent sessions per process with idle sessions costing < 64 KiB each. | S |

### Determinism and resources (NFR-DET)

| ID | Requirement | Pri |
|---|---|---|
| NFR-DET-01 | Zero heap allocations on the inbound and outbound hot paths after warm-up. | M |
| NFR-DET-02 | No locks, no blocking syscalls other than socket I/O, and no exceptions on the hot path. | M |
| NFR-DET-03 | All memory pre-sized from configuration; behaviour on exhaustion is defined (back-pressure or reject), never undefined. | M |

### Reliability (NFR-REL)

| ID | Requirement | Pri |
|---|---|---|
| NFR-REL-01 | No message loss across process crash beyond the configured durability window. | M |
| NFR-REL-02 | Every decoder survives arbitrary input (continuous fuzzing, no crash, no UB under sanitizers). | M |
| NFR-REL-03 | 72-hour soak test with randomised disconnects and gaps completes with no leaks and consistent sequence state. | M |

### Portability (NFR-POR)

| ID | Requirement | Pri |
|---|---|---|
| NFR-POR-01 | C++20; GCC ≥ 12, Clang ≥ 16, MSVC 19.38+ (VS 2022 17.8+). | M |
| NFR-POR-02 | Linux x86-64 is the performance reference platform; Linux aarch64 and Windows x64 are supported functionally. | M |
| NFR-POR-03 | SIMD paths (AVX2, AVX-512, NEON) are optional, with a scalar fallback chosen at runtime. | M |

### Security (NFR-SEC)

| ID | Requirement | Pri |
|---|---|---|
| NFR-SEC-01 | Bounds-checked parsing; maximum message size and field count enforced before any processing. | M |
| NFR-SEC-02 | Credentials never written to logs; password fields masked in all log outputs. | M |
| NFR-SEC-03 | Dependency set kept minimal and pinned; SBOM produced per release. | S |

### Maintainability and quality (NFR-MNT, NFR-TST)

| ID | Requirement | Pri |
|---|---|---|
| NFR-MNT-01 | Module dependency rules enforced in the build (no upward or cyclic dependencies). | M |
| NFR-MNT-02 | Public API documented; every public header compiles standalone. | M |
| NFR-MNT-03 | clang-format and clang-tidy clean; warnings are errors in CI. | M |
| NFR-TST-01 | ≥ 90% line and ≥ 80% branch coverage on `core`, `codec`, `session`, `store`, `sbe`, `fixp`. | M |
| NFR-TST-02 | ASan, UBSan and TSan jobs in CI. | M |
| NFR-TST-03 | Performance regression gate: CI fails if a tracked benchmark regresses > 5% (median of repeated runs). | S |

## Constraints

- **Language and build:** C++20 with CMake ≥ 3.25 ([ADR-0001](adr/0001-language-cpp20.md), arriving in design commit 3).
- **Licensing:** dependencies must be compatible with Apache-2.0 distribution.
- **Standards:** FIX specifications are used under the FIX Trading Community licence terms. Dictionaries shipped in the repository must be redistributable (QuickFIX dictionaries are BSD-style; Orchestra FIX Latest is Creative Commons).
- **No runtime network dependencies** (no licence servers, no telemetry).

## Traceability

Each design document states which requirements it satisfies, and each test suite is tagged with requirement IDs (`TFX_REQ("FR-SES-04")`). A generated traceability report (`tools/trace`) lists every requirement with its design section, implementing module and passing tests. The report is a release gate: no `M` requirement may lack a passing test at 1.0.
