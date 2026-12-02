# Binary Stack: SBE, SOFH and FIXP

> **Status:** draft v2 (Java rework, design commit 14)\
> **Satisfies:** FR-BIN-01..06, FR-DIC-06, G4, ADR-0003

## Why a binary stack

Tagvalue is fixed by ISO 3531-1. It is human-readable, but every field repeats its tag in ASCII, every number is text, and every field must be scanned to find the next. The FIX Trading Community's High Performance Working Group standardised three layers that keep FIX semantics but remove that overhead:

| Layer | Standard | Replaces | Gain |
|---|---|---|---|
| Encoding | **SBE** (Simple Binary Encoding; also an ISO/IEC standard since 2025) | tagvalue | Fixed offsets; native binary integers and decimals; no tags on the wire for fixed fields; decode is pointer arithmetic |
| Framing | **SOFH** (Simple Open Framing Header) | 8/9/10 framing | 6-byte header with length and encoding type; no checksum scan |
| Session | **FIXP** (FIX Performance Session Layer) | FIX session (FIXT) | Lightweight; delivery guarantees chosen per flow; implicit sequence numbers |

This is how TuringFix makes messages **smaller and faster while remaining fully standards-compliant** (G4).

**Illustrative size comparison** (to be measured precisely in M7; layouts from the generated FIX 4.4 SBE schema):

| Message | Tagvalue (typical) | SBE (fixed block + framing) | Approx. ratio |
|---|---|---|---|
| NewOrderSingle (ClOrdID, Account, Symbol, Side, TransactTime, OrderQty, OrdType, Price, TimeInForce) | ~170–200 B | ~80–90 B | ~2× |
| ExecutionReport (fill) | ~250–320 B | ~110–140 B | ~2–2.5× |
| Heartbeat | ~60–70 B (full FIX header) | 10–14 B (FIXP Sequence) | ~5× |

Most of the saving on application messages comes from dropping tags, delimiters and ASCII numbers. On session messages it comes from FIXP's minimal headers (no CompIDs or SendingTime per message).

## SOFH framing

```
 0               1               2               3
 0 1 2 3 4 5 6 7 0 1 2 3 4 5 6 7 0 1 2 3 4 5 6 7 0 1 2 3 4 5 6 7
+---------------------------------------------------------------+
|              Message_Length (uint32, big-endian)              |  includes these 6 bytes
+-------------------------------+-------------------------------+
|  Encoding_Type (uint16, BE)   |  message payload …            |
+-------------------------------+-------------------------------+
```

- Encoding types recognised: SBE little-endian `0xEB50`, SBE big-endian `0x5BE0`, plus the other codes registered in the SOFH specification (tagvalue, FIXML, JSON, GPB, ASN.1). Unknown types are **skipped** using the length, as the standard requires. This lets one stream mix encodings (FR-BIN-01).
- The SOFH framer is about 10 lines of hot code: read 6 bytes, bounds-check against `MaxMessageSize`, emit an (offset, length) pair.
- Some venues use non-standard framing headers (for example little-endian lengths, or a length that excludes the header). Venue profiles parameterise the framer (byte order, inclusive/exclusive length, header size) instead of forking it.

## SBE codec

### Model

An SBE message is a **message header**, a **fixed-size root block**, then zero or more **repeating groups** (each with its own fixed-size entry blocks, possibly nested), then **variable-length data** fields.

```
+---------------- message header (8 B) ----------------+
| blockLength u16 | templateId u16 | schemaId u16 | version u16 |
+-------------------------------------------------------+
| root block (blockLength bytes, fields at fixed offsets)|
+-------------------------------------------------------+
| group: blockLength u16 | numInGroup u16 | entries …    |   (repeat per group)
+-------------------------------------------------------+
| varData: length u16/u32 | bytes …                      |   (repeat per var field)
+-------------------------------------------------------+
```

### Implementation

- **Generated flyweights.** The code generator emits, per message, a decoder and an encoder class that wrap a `Bytes` region (offset + length). Field accessors are loads and stores at constant offsets with explicit endianness (`getLongLE`, `putIntLE`). After C2 inlining they compile to single load and store instructions on little-endian hosts. One decoder instance is reused per connection, so nothing is allocated per message.
- **Schema evolution** (SBE extension rules): decoders always advance by the *received* `blockLength` (not the compiled one), so newer senders with appended fields are readable. Fields added in later versions are presented as absent (null) when `version` is older. Groups and var-data added in SBE 2.0 at the end of a message or group are handled the same way (FR-BIN-02).
- **Null values** use the SBE sentinels (for example `INT64_MIN` for optional int64 and `0` for an optional char), surfaced as `hasX()` / `x()` pairs in the generated API (no `Optional`, no boxing), mirroring the tagvalue flyweights.
- **Bounds safety.** Decoders validate `blockLength`, `numInGroup × entry blockLength` and var-data lengths against the frame size **before** exposing accessors. This is one check per group, not per field, and every decoder is fuzzed with Jazzer (NFR-REL-02).
- **Runtime schema mode.** A schema loaded at runtime (from XML, via StAX) drives a generic interpreter. It is used by tools and for logging unknown venues, not on the hot path.

### Mapping FIX semantics to SBE (FR-DIC-06)

For dictionaries that originate as tagvalue (FIX 4.4, FIX 5.0 SP2, dialects), `tfxgen` derives an SBE schema:

| FIX type | SBE encoding | Default layout rule |
|---|---|---|
| int, SeqNum, Length, NumInGroup | `int32` / `uint32` | `uint32` for counts and sequence numbers |
| Price, Qty, Amt (Decimal) | `decimal64` composite (int64 mantissa + int8 exponent) or `decimal` with a constant exponent | Constant exponent per field where the layout overlay sets one (faster, smaller) |
| char / enum (single char) | `char` with `validValue`s | Enum generated from the code set |
| String with a known max length (ClOrdID, Symbol) | fixed `char[N]` | N from Orchestra length, or the overlay, default 20 |
| Unbounded String, Text | varData (`varStringEncoding`) | Placed after groups |
| UTCTimestamp | `uint64` nanoseconds since epoch (`time` composite, `unit=nanosecond`) | |
| Boolean | `uint8` enum (0/1) | |
| MultipleCharValue | `set` (bitset) when the code set has ≤ 64 values | |
| data | varData | |
| Repeating group | SBE group, entry fields ordered as the dictionary | `groupSizeEncoding` (u16/u16) |

- **SBE `id` = FIX tag number** and **`semanticType` = FIX datatype**, so tools can always translate SBE back to tagvalue for logs and debugging.
- Layout overrides (field order, fixed lengths, constant exponents, presence) live in `*.sbe-layout.yaml` next to the dictionary. Venue schemas (CME iLink 3, B3 BOE) are consumed as published and need no derivation.

### One application, two wire stacks (FR-BIN-05)

Generated code provides a **wire-agnostic interface** per message (`io.turingfix.fix44.NewOrderSingle`), implemented by both the tagvalue flyweight (`NewOrderSingleDecoder`) and the SBE flyweight (`NewOrderSingleSbeDecoder`). Application handlers are written against the interface. Each session uses only one implementation, so the call site stays monomorphic in practice and C2 inlines it. Switching a session from `Protocol=FIX` to `Protocol=FIXP-SBE` is a configuration change.

## FIXP session

FIXP (version 1.1) is implemented in `turingfix-fixp` as a sans-I/O state machine, exactly like the [FIX session layer](08-session-layer.md#design-principle-a-sans-io-state-machine).

### Flow types

Each direction (flow) of a FIXP session declares one type:

| Flow type | Guarantee | Sequence numbers | Recovery | Typical use |
|---|---|---|---|---|
| **Recoverable** | Exactly once | Yes | RetransmitRequest / Retransmission | Execution reports from a venue |
| **Idempotent** | At most once | Yes | Gaps reported with NotApplied; the sender decides whether to resend | Order entry towards a venue |
| **Unsequenced** | None at session level | No | Application's responsibility | Market data, quotes |
| **None** | No application messages in this direction | — | — | One-way flows |

### Session messages and lifecycle

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Server
    C->>S: Negotiate (SessionId UUIDv4, Timestamp, ClientFlow, Credentials)
    S-->>C: NegotiationResponse (ServerFlow) or NegotiationReject
    C->>S: Establish (SessionId, Timestamp, KeepaliveInterval, NextSeqNo, Credentials)
    S-->>C: EstablishmentAck (NextSeqNo, KeepaliveInterval) or EstablishmentReject
    Note over C,S: Application messages flow,<br/>sequence numbers are implicit after each Sequence message
    C->>S: Sequence (NextSeqNo), sent as keep-alive when idle
    S-->>C: Sequence (NextSeqNo)
    C->>S: RetransmitRequest (FromSeqNo, Count), recoverable flow only
    S-->>C: Retransmission (NextSeqNo, Count) + messages, or RetransmitReject
    S-->>C: NotApplied (FromSeqNo, Count), idempotent flow gap
    C->>S: Terminate (Code), transport can close
    Note over C,S: A logical session (UUID) may span several TCP connections<br/>(re-Establish with the same SessionId)
```

| Message | Direction | Purpose |
|---|---|---|
| Negotiate / NegotiationResponse / NegotiationReject | C→S / S→C | Create a logical session, declare flow types |
| Establish / EstablishmentAck / EstablishmentReject | C→S / S→C | Bind the session to this transport connection; agree keep-alive; announce NextSeqNo |
| Sequence | both | Starts implicit sequencing; doubles as heartbeat |
| UnsequencedHeartbeat | both | Keep-alive for unsequenced flows |
| RetransmitRequest / Retransmission / RetransmitReject | both | Recoverable-flow gap recovery |
| NotApplied | S→C | Idempotent-flow gap notification |
| Context | both | Multiplexed sessions over one transport (optional) |
| FinishedSending / FinishedReceiving | both | Graceful end of a logical session |
| Terminate | both | End this transport binding |

Key implementation points:
- **Implicit sequence numbers.** After a `Sequence(NextSeqNo=n)`, each following application message is number n, n+1, … with no per-message sequence field. The receiver increments on each application message. The journal still stores explicit sequence numbers, so retransmissions are identical to the original sends.
- **Keep-alive.** If nothing has been sent for `KeepaliveInterval`, send `Sequence` (or `UnsequencedHeartbeat`). If nothing has been received for the peer's interval × a multiplier, Terminate.
- **Timestamps** in session messages are nanoseconds since epoch, from the cached wall clock.
- **Venue variations** are handled by profiles. For example, some venues carry explicit sequence numbers in business messages instead of relying on implicit sequencing, or define additional session messages. Profiles adjust field mapping without changing the core state machine.

### Persistence

FIXP flows reuse the [journal](09-persistence-and-recovery.md#journal-format-default-store) unchanged: a recoverable outbound flow appends `OUT_MSG` records (SOFH+SBE bytes). The state page additionally stores the session UUID and the per-flow sequence numbers. An idempotent outbound flow journals too, so the application can inspect which orders a NotApplied range covers.

## Venue profiles

| Profile | Stack | Notes | Priority |
|---|---|---|---|
| `fixp-generic` | SOFH + SBE + FIXP 1.1 | Standard behaviour; TuringFix-to-TuringFix and conformance tests | M7 |
| `cme-ilink3` | SOFH (venue-flavoured) + SBE + FIXP variant | HMAC-signed Negotiate/Establish; explicit sequence numbers in business messages | post-1.0 (C) |
| `b3-boe` | SOFH + SBE + FIXP variant | Binary EntryPoint | post-1.0 (C) |

Profiles are data plus small hook functions (credentials signing, field mapping). They are never forks of the state machine.
