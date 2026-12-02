# Architecture Overview

> **Status:** draft v2 (Java rework, design commit 12)\
> **Satisfies:** NFR-DET-01..03, NFR-MNT-01, FR-BIN-05, G1–G4

## Architectural drivers

| Driver | Consequence for the architecture |
|---|---|
| Low-microsecond, predictable latency with zero GC (NFR-LAT, NFR-DET) | Thread-per-core *shards*, run-to-completion, flyweights over off-heap buffers, no locks or allocation on the hot path, pre-sized pools, explicit warm-up |
| QuickFIX/J completeness (G1, G7) | Full session-layer state machine, dictionary-driven validation, QuickFIX/J-compatible settings and a `quickfix.*` migration shim |
| Two wire stacks, one application (G4, FR-BIN-05) | Protocol layers behind narrow interfaces; one schema IR feeds both the tagvalue and SBE code generators |
| Provable compliance (G5) | Session and FIXP state machines are **sans-I/O**: pure functions of (state, event, time) → (state, actions), driven deterministically by tests |
| Operability (G8) | Every state change and message is journaled; observability runs on a separate thread fed by lock-free queues |
| Future-proof Java (NFR-POR) | Standard JDK APIs only: VarHandles on Java 21, FFM on 22+ (multi-release JAR); no `sun.misc.Unsafe`; the Vector API is optional |

## Layered model

TuringFix is a stack of libraries. Each layer depends only on layers below it (NFR-MNT-01). The wire stack is chosen per session: **tagvalue + FIX session** (blue lane) or **SBE + SOFH + FIXP** (violet lane). Dictionaries, storage and observability serve several layers, so they sit to the side.

<div class="stack">
<div class="main">
<div class="layer app"><div class="ln"><b>Application</b><code>user code</code></div><div class="chips"><span class="chip">Order entry / OMS / algo</span><span class="chip">Market-data handlers</span><span class="chip">Generated typed views &amp; builders</span></div></div>
<div class="arrow">▼ callbacks · send() ▲</div>
<div class="layer api"><div class="ln"><b>Engine API</b><code>io.turingfix.engine</code></div><div class="chips"><span class="chip">Application (7 callbacks)</span><span class="chip">Session handle</span><span class="chip">Settings / SettingsBuilder</span><span class="chip">Admin API</span><span class="chip">QuickFIX/J shim</span></div></div>
<div class="layer eng"><div class="ln"><b>Engine runtime</b><code>turingfix-engine</code></div><div class="chips"><span class="chip">Shards (event loops)</span><span class="chip">Session registry</span><span class="chip">Initiator connector</span><span class="chip">Acceptor listener</span><span class="chip">Timing wheel</span><span class="chip">Service thread</span></div></div>
<div class="split">
<div class="layer a"><div class="ln"><b>FIX session</b><code>turingfix-session</code></div><div class="chips"><span class="chip">FIX4 / FIXT / LFIXT profiles</span><span class="chip">Sequence &amp; resend</span><span class="chip">Heartbeats</span><span class="chip">Schedules</span></div></div>
<div class="layer b"><div class="ln"><b>FIXP session</b><code>turingfix-fixp</code></div><div class="chips"><span class="chip">Negotiate / Establish</span><span class="chip">Recoverable · Idempotent</span><span class="chip">Unsequenced</span><span class="chip">Retransmit</span></div></div>
</div>
<div class="split">
<div class="layer a"><div class="ln"><b>Tagvalue codec</b><code>turingfix-tagvalue</code></div><div class="chips"><span class="chip">Framer 8/9/10</span><span class="chip">SWAR / Vector tokenizer</span><span class="chip">Validator</span><span class="chip">Writer &amp; templates</span></div></div>
<div class="layer b"><div class="ln"><b>SBE codec + SOFH</b><code>turingfix-sbe</code></div><div class="chips"><span class="chip">SOFH framer</span><span class="chip">Flyweight decoders</span><span class="chip">Encoders</span><span class="chip">Schema evolution</span></div></div>
</div>
<div class="layer trn"><div class="ln"><b>Transport</b><code>turingfix-transport</code></div><div class="chips"><span class="chip">TCP initiator / acceptor sockets</span><span class="chip">FIXS / TLS (SSLEngine)</span><span class="chip">Zero-GC NIO selector</span><span class="chip">Busy-poll</span><span class="chip">Onload (transparent)</span></div></div>
<div class="layer core"><div class="ln"><b>Core runtime</b><code>turingfix-core</code></div><div class="chips"><span class="chip">Off-heap Bytes (VarHandle / FFM)</span><span class="chip">Object pools</span><span class="chip">SPSC / MPSC rings</span><span class="chip">Primitive collections</span><span class="chip">ASCII views</span><span class="chip">Decimal (long)</span><span class="chip">Clocks</span></div></div>
</div>
<div class="side">
<div class="layer dict"><div class="ln"><b>Dictionaries</b></div><div class="chips"><span class="chip">QuickFIX XML</span><span class="chip">Orchestra</span><span class="chip">Overlays</span><span class="chip">IR</span><span class="chip">tfxgen</span></div></div>
<div class="layer store"><div class="ln"><b>Store</b></div><div class="chips"><span class="chip">Mapped journal</span><span class="chip">State page</span><span class="chip">Recovery</span><span class="chip">Memory / Null</span></div></div>
<div class="layer obs"><div class="ln"><b>Observability</b></div><div class="chips"><span class="chip">Binary logs</span><span class="chip">Metrics</span><span class="chip">Histograms</span><span class="chip">JFR · JMX</span><span class="chip">Admin</span></div></div>
</div>
</div>
<div class="lane-legend"><span><i style="background:var(--lane-a)"></i>Classic lane: tagvalue + FIX session (ISO 3531)</span><span><i style="background:var(--lane-b)"></i>Binary lane: SBE + SOFH + FIXP</span><span><i style="background:var(--lane-x)"></i>Shared foundations</span></div>

## Module map

Each module is a Gradle subproject producing one JAR and one JPMS module. Packages under `…internal` are not exported.

| Gradle module | JPMS module / root package | Responsibility | Depends on |
|---|---|---|---|
| `turingfix-core` | `io.turingfix.core` | Off-heap `Bytes` (VarHandle / FFM), ASCII views, object pools, SPSC/MPSC rings, primitive collections, clocks, `Decimal`, status codes | — |
| `turingfix-dict` | `io.turingfix.dict` | Dictionary IR, QuickFIX-XML and Orchestra loaders (StAX), runtime dictionary | core |
| `turingfix-codegen` (tool + Gradle plugin) | `io.turingfix.codegen` | Code generator: Java field constants, enums, flyweights, builders, dispatchers; SBE schemas | dict |
| `turingfix-tagvalue` | `io.turingfix.tagvalue` | Framer, SWAR tokenizer, `MessageView`, validator, `MessageWriter`, templates | core, dict |
| `turingfix-sbe` | `io.turingfix.sbe` | SBE runtime (header, groups, var-data), SOFH framer, schema loader | core, dict |
| `turingfix-session` | `io.turingfix.session` | Classic FIX session state machine, schedule, sequence management | core, tagvalue |
| `turingfix-fixp` | `io.turingfix.fixp` | FIXP state machine and session messages | core, sbe |
| `turingfix-store` | `io.turingfix.store` | `MessageStore` interface, memory store, mapped journal, recovery | core |
| `turingfix-transport` | `io.turingfix.transport` | Non-blocking NIO channels, zero-GC poller, TLS (`SSLEngine`), connector and listener | core |
| `turingfix-obs` | `io.turingfix.obs` | Async binary logger, counters, histograms, JFR events, JMX, Prometheus exporter | core |
| `turingfix-engine` | `io.turingfix.engine` | Shards, registry, initiator/acceptor, settings, application API, admin, warm-up | all of the above |
| `turingfix-compat-qfj` | `io.turingfix.compat.qfj` (+ `quickfix.*` look-alikes) | QuickFIX/J source-level migration shim | engine |
| `turingfix-simd` (optional) | `io.turingfix.simd` | Vector API tokenizer (`jdk.incubator.vector`) | tagvalue |

Generated code (`turingfix-fix44`, `turingfix-fix50sp2`, …) is produced at build time by the `io.turingfix.codegen` Gradle plugin from the dictionaries in `spec/`. Applications depend only on the versions they use.

## Threading model summary

Full details are in [Core Runtime](05-core-runtime.md) and [ADR-0002](adr/0002-shard-per-core-threading.md).

- A **shard** is one OS thread, optionally pinned to an isolated core, which owns a set of sessions **and** their sockets, timers and store writers. A session never moves between shards while connected.
- Each shard runs a **run-to-completion loop**: poll I/O → frame → decode → session logic → application callback → encode → write. No hand-off between threads happens on this path.
- Application callbacks run **on the shard thread** by default (lowest latency). Applications that block can opt into a hand-off queue to their own thread (QuickFIX "threaded" behaviour, but explicit).
- Work that is not latency-critical runs on a **service thread**: connecting and accepting, TLS handshakes, log formatting, metrics export, journal `force()` and admin requests.
- Cross-thread communication uses only bounded lock-free rings (SPSC where possible, MPSC for application sends from arbitrary threads).

## Component interactions

The diagram shows every runtime component, which thread owns it, and the rings that connect threads. Solid arrows are calls on the same thread; dashed arrows cross threads through a ring.

```mermaid
flowchart LR
    subgraph APPT["Application threads (optional)"]
      AT["Strategy / OMS thread"]
    end
    subgraph SH["Shard thread N (pinned core)"]
      direction TB
      RX["Poller<br/>NIO selector / busy-poll"]
      FR["Framer<br/>8/9/10 or SOFH"]
      DC["Decoder + validator<br/>tagvalue / SBE"]
      FSM["Session FSM<br/>FIX / FIXP"]
      CB["Application callbacks"]
      ENC["Encoder / templates"]
      JR["Journal append<br/>(mapped segment)"]
      TW["Timing wheel"]
      RX --> FR --> DC --> FSM --> CB
      CB --> ENC
      FSM --> ENC
      ENC --> JR --> RX
      TW --> FSM
    end
    subgraph SV["Service thread"]
      direction TB
      CON["Initiator connector<br/>DNS · connect · TLS"]
      LIS["Acceptor listener<br/>accept · peek Logon · TLS"]
      LOG["Log writer"]
      MET["Metrics + histograms"]
      ADM["Admin server"]
      SYN["Journal sync + segment pre-map"]
    end
    AT -.->|"MPSC send ring"| ENC
    CON -.->|"control ring: socket hand-over"| RX
    LIS -.->|"control ring: socket + pre-read bytes"| RX
    ADM -.->|"control ring: commands"| FSM
    FSM -.->|"SPSC: connect requests"| CON
    SH -.->|"SPSC: log records, counters, samples"| LOG
    SH -.->|"SPSC"| MET
    JR -.->|"segment ready / sync"| SYN
```

### Interaction matrix

| From → To | Mechanism | Carries | Hot path? |
|---|---|---|---|
| Reactor → Framer → Decoder → Session → App | Direct calls (same thread) | Spans into the receive ring | **Yes** |
| App (shard thread) → Encoder → Journal → Reactor | Direct calls | Encoded bytes in the send ring | **Yes** |
| App thread → Shard | MPSC send ring | Pre-encoded body + session handle | Yes (one hop) |
| Session → Service (connector) | SPSC control ring | "Connect session S" requests | No |
| Service (connector / listener) → Shard | Control ring | Connected socket, TLS state, pre-read bytes | No (once per connection) |
| Admin → Shard | Control ring | Logon, logout, reset, set-seq commands | No |
| Shard → Service | SPSC event rings | Log records, counters, latency samples, journal events | Write only (buffer copy) |
| Service → Journal files | `force()`, file extend, map next segment | Durability and next segment | No |

## Life of an inbound message (tagvalue)

```mermaid
sequenceDiagram
    autonumber
    participant NIC as Socket / NIC
    participant R as Shard reactor
    participant F as Framer
    participant P as Tokenizer + Validator
    participant S as Session FSM
    participant A as Application
    participant J as Journal (async)
    NIC->>R: readable (selector / busy poll)
    R->>F: channel.read() into the off-heap receive buffer
    F->>F: find 8=…|9=len| → message boundary, verify 10=checksum
    F->>P: span of one complete message
    P->>P: SWAR scan SOH/'=' → int[] field index (tag, offset, len)
    P->>S: MessageView (zero-copy)
    S->>S: MsgSeqNum check, PossDup, admin handling
    alt application message, in sequence
        S->>A: fromApp(view, session)
    else gap detected
        S->>R: queue ResendRequest
    end
    S-->>J: inbound seq advanced (event record)
```

There are **no allocations and no copies** between `read()` and `fromApp`: the flyweight view points into the connection's off-heap receive buffer, which stays valid until the callback returns.

## Life of an outbound message (tagvalue)

```mermaid
sequenceDiagram
    autonumber
    participant A as Application
    participant S as Session FSM
    participant W as MessageWriter / Template
    participant J as Journal
    participant T as Transport
    A->>S: send(builder) on shard thread
    S->>W: stamp header (34 seq, 52 time, 49/56 comp IDs)
    W->>W: patch template fields, compute 9 and 10 incrementally
    W->>J: append bytes to mapped journal segment (buffer copy, no syscall)
    W->>T: write() / send() from the same buffer
    T-->>S: partial write → keep tail in send buffer, arm writable
```

Sends from a non-shard thread go into the shard's MPSC **send ring** as a pre-encoded body plus metadata. The shard stamps header fields and writes during its next loop iteration, so sequence numbers are always assigned on the owning thread.

## Dependency rules

Enforced by Gradle module dependencies, JPMS `exports`, and ArchUnit tests in CI:

1. `turingfix-core` depends on nothing in TuringFix and on no third-party library: JDK only.
2. Codecs (`tagvalue`, `sbe`) do not know about channels, sessions or threads.
3. Session state machines (`session`, `fixp`) perform **no I/O and read no clocks**. Time is an input parameter and I/O is an output action. This keeps them deterministic and testable to 100% branch coverage.
4. `transport` knows bytes and channels, not FIX.
5. Only `engine` composes the layers; only `engine` and tools may depend on `obs` exporters.
6. Only packages listed in each `module-info.java` are API. `…internal` packages may change freely.
7. Classes annotated `@HotPath` are checked by ArchUnit and Error Prone rules: no `new` outside constructors and pools, no boxing, no capturing lambdas, no `String` concatenation ([ADR-0008](adr/0008-zero-gc-programming-model.md)).

## Cross-cutting decisions

| Topic | Decision | Record |
|---|---|---|
| Language and runtime | Java 21+ (multi-release JAR), Gradle, zero GC in steady state | [ADR-0007](adr/0007-language-java-zero-gc.md) (supersedes ADR-0001) |
| Threading | Shard-per-core, run-to-completion | [ADR-0002](adr/0002-shard-per-core-threading.md) |
| Encodings | One schema IR, two wire stacks | [ADR-0003](adr/0003-one-schema-two-wire-stacks.md) |
| Programming model and errors | Flyweights, pools, no hot-path allocation; status codes, not exceptions | [ADR-0008](adr/0008-zero-gc-programming-model.md) (supersedes ADR-0004) |
| Off-heap memory and dependencies | VarHandle / FFM, no Unsafe; JDK-only core | [ADR-0009](adr/0009-off-heap-memory-and-dependencies.md) (supersedes ADR-0006) |
| Licence | Apache-2.0 (proposed) | [ADR-0005](adr/0005-licence.md) |
