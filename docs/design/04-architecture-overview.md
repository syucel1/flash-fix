# Architecture Overview

> **Status:** draft v1 (design commit 3)\
> **Satisfies:** NFR-DET-01..03, NFR-MNT-01, FR-BIN-05, G1–G4

## Architectural drivers

| Driver | Consequence for the architecture |
|---|---|
| Sub-microsecond, predictable latency (NFR-LAT, NFR-DET) | Thread-per-core *shards*, run-to-completion, no locks or allocation on the hot path, pre-sized memory |
| QuickFIX completeness (G1) | Full session-layer state machine, dictionary-driven validation, QuickFIX-compatible configuration and API vocabulary |
| Two wire stacks, one application (G4, FR-BIN-05) | Protocol layers behind narrow interfaces; one schema IR feeds both the tagvalue and SBE code generators |
| Provable compliance (G5) | Session and FIXP state machines are **sans-I/O**: pure functions of (state, event, time) → (state, actions), driven deterministically by tests |
| Operability (G8) | Every state change and message is journaled; observability runs on a separate thread fed by lock-free queues |
| Portability (NFR-POR) | Platform-specific I/O, clocks and SIMD hidden behind small interfaces with portable fallbacks |

## Layered model

TuringFix is a stack of libraries. Each layer depends only on layers below it (NFR-MNT-01). The wire stack is chosen per session: **tagvalue + FIX session** or **SBE + SOFH + FIXP**.

```mermaid
flowchart TB
    APP["Application<br/>(user code)"]
    API["Engine API<br/>Application callbacks · Session handles · Settings · Admin"]
    ENG["Engine runtime<br/>Shards · Session registry · Initiator / Acceptor · Timers"]
    subgraph SESS["Session layer (sans-I/O)"]
      FS["FIX session<br/>FIX4 / FIXT / LFIXT"]
      FP["FIXP session<br/>Recoverable / Idempotent / Unsequenced"]
    end
    subgraph PRES["Presentation (codecs)"]
      TV["Tagvalue codec<br/>framer · tokenizer · validator · writer"]
      SBE["SBE codec<br/>flyweights · SOFH framing"]
    end
    STORE["Store<br/>memory · mmap journal"]
    TRN["Transport<br/>TCP · TLS (FIXS) · epoll / busy-poll / bypass"]
    DICT["Dictionary IR + generated code<br/>QuickFIX XML · Orchestra"]
    CORE["Core runtime<br/>buffers · pools · queues · clocks · decimal · expected"]
    OBS["Observability<br/>binary log · metrics · histograms"]

    APP --> API --> ENG
    ENG --> FS & FP
    FS --> TV
    FP --> SBE
    ENG --> STORE
    ENG --> TRN
    TV --> DICT
    SBE --> DICT
    FS & FP & TV & SBE & STORE & TRN --> CORE
    ENG -.events.-> OBS
```

## Module map

| Module (CMake target) | Namespace | Responsibility | Depends on |
|---|---|---|---|
| `tfx_core` | `tfx::core` | Byte buffers, pools, SPSC/MPSC rings, clocks, `Decimal`, `Expected`, small containers, CPU/SIMD detection | — |
| `tfx_dict` | `tfx::dict` | Dictionary IR, QuickFIX-XML and Orchestra loaders, runtime dictionary | core |
| `tfxgen` (tool) | — | Code generator: C++ fields, enums, views, builders, dispatchers; SBE schemas | dict |
| `tfx_tagvalue` | `tfx::tv` | Framer, SIMD tokenizer, `MessageView`, validator, `MessageWriter`, templates | core, dict |
| `tfx_sbe` | `tfx::sbe` | SBE runtime (header, groups, var-data), SOFH framer, schema loader | core, dict |
| `tfx_session` | `tfx::session` | Classic FIX session state machine, schedule, sequence management | core, tagvalue |
| `tfx_fixp` | `tfx::fixp` | FIXP state machine and session messages | core, sbe |
| `tfx_store` | `tfx::store` | `MessageStore` interface, memory store, mmap journal, recovery | core |
| `tfx_transport` | `tfx::net` | Socket abstraction, reactor backends, TLS, connectors and listeners | core |
| `tfx_obs` | `tfx::obs` | Async binary logger, metrics registry, HdrHistogram, exporters | core |
| `tfx_engine` | `tfx` | Shards, registry, initiator/acceptor, settings, application API, admin | all of the above |
| `tfx_compat` | `tfx::compat` | QuickFIX source-level migration shim | engine |

Generated code (`tfx_gen_fix44`, `tfx_gen_fix50sp2`, …) is produced at build time by `tfxgen` from the dictionaries in `spec/`. Applications link only the versions they use.

## Threading model summary

Full details are in [Core Runtime](05-core-runtime.md) and [ADR-0002](adr/0002-shard-per-core-threading.md).

- A **shard** is one OS thread, optionally pinned to an isolated core, which owns a set of sessions **and** their sockets, timers and store writers. A session never moves between shards while connected.
- Each shard runs a **run-to-completion loop**: poll I/O → frame → decode → session logic → application callback → encode → write. No hand-off between threads happens on this path.
- Application callbacks run **on the shard thread** by default (lowest latency). Applications that block can opt into a hand-off queue to their own thread (QuickFIX "threaded" behaviour, but explicit).
- Work that is not latency-critical runs on a **service thread**: log draining and formatting, metrics export, journal `msync`, admin requests, DNS resolution and reconnect scheduling.
- Cross-thread communication uses only bounded lock-free rings (SPSC where possible, MPSC for application sends from arbitrary threads).

```mermaid
flowchart LR
    subgraph S1["Shard 1 (core 2)"]
      L1["event loop"] --> SA["session A"] & SB["session B"]
    end
    subgraph S2["Shard 2 (core 3)"]
      L2["event loop"] --> SC["session C"]
    end
    subgraph SV["Service thread (core 0/1)"]
      LOG["log drain"] --- MET["metrics"] --- ADM["admin"] --- SYNC["journal sync"]
    end
    T1["App thread X"] -- "MPSC send ring" --> L1
    S1 -- "SPSC event rings" --> SV
    S2 -- "SPSC event rings" --> SV
```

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
    NIC->>R: readable (epoll / busy poll)
    R->>F: recv() into connection ring buffer
    F->>F: find 8=…|9=len| → message boundary, verify 10=checksum
    F->>P: span of one complete message
    P->>P: SIMD scan SOH/'=' → field index (tag→offset,len)
    P->>S: MessageView (zero-copy)
    S->>S: MsgSeqNum check, PossDup, admin handling
    alt application message, in sequence
        S->>A: fromApp(view, session)
    else gap detected
        S->>R: queue ResendRequest
    end
    S-->>J: inbound seq advanced (event record)
```

There are **no allocations and no copies** between `recv()` and `fromApp`: the view points into the connection's receive buffer, which stays valid until the callback returns.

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
    W->>J: append bytes to mmap journal (memcpy, no syscall)
    W->>T: write() / send() from the same buffer
    T-->>S: partial write → keep tail in send buffer, arm writable
```

Sends from a non-shard thread go into the shard's MPSC **send ring** as a pre-encoded body plus metadata. The shard stamps header fields and writes during its next loop iteration, so sequence numbers are always assigned on the owning thread.

## Dependency rules

Enforced by CMake target visibility and a `tools/depcheck` script in CI:

1. `core` depends on nothing in TuringFix and on no third-party library except optional SIMD intrinsics headers.
2. Codecs (`tagvalue`, `sbe`) do not know about sockets, sessions or threads.
3. Session state machines (`session`, `fixp`) perform **no I/O and read no clocks**. Time is an input parameter and I/O is an output action. This keeps them deterministic and testable to 100% branch coverage.
4. `transport` knows bytes and connections, not FIX.
5. Only `engine` composes the layers; only `engine` and `tools` may depend on `obs` exporters.
6. Public headers live in `include/turingfix/`. Anything under `src/` is private and may change freely.

## Cross-cutting decisions

| Topic | Decision | Record |
|---|---|---|
| Language and standard | C++20, CMake | [ADR-0001](adr/0001-language-cpp20.md) |
| Threading | Shard-per-core, run-to-completion | [ADR-0002](adr/0002-shard-per-core-threading.md) |
| Encodings | One schema IR, two wire stacks | [ADR-0003](adr/0003-one-schema-two-wire-stacks.md) |
| Error handling | No exceptions on hot path; `Expected<T, Error>` | [ADR-0004](adr/0004-error-handling.md) |
| Licence | Apache-2.0 (proposed) | [ADR-0005](adr/0005-licence.md) |
| Third-party dependencies | Minimal, pinned, optional where possible | [ADR-0006](adr/0006-dependencies.md) |
