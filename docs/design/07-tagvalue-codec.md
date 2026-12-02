# Tagvalue Codec

> **Status:** draft v2 (Java rework, design commit 13)\
> **Satisfies:** FR-COD-01..10, NFR-LAT-01, NFR-DET-01, NFR-SEC-01, NFR-REL-02

The tagvalue codec (`turingfix-tagvalue`) turns bytes into validated, zero-copy message views and builds outbound messages directly into the send buffer. It is the most latency-critical code in TuringFix. The budget is **≤ 250 ns** to decode and validate a ~200-byte ExecutionReport on C2-compiled code, with **zero allocation** (NFR-LAT-01, NFR-DET-01).

## Wire format recap

```
8=FIX.4.4␁9=148␁35=8␁49=BROKER␁56=CLIENT␁34=1201␁52=20261201-22:31:00.123456␁ … ␁10=087␁
└── BeginString ─┘└ BodyLength ┘└──────────────── body (BodyLength bytes) ────────────┘└ CheckSum ┘
```

- Fields are `tag=value` followed by SOH (`0x01`, shown as `␁`). Tags are positive integers without leading zeros.
- The first three fields are always BeginString(8), BodyLength(9) and MsgType(35). The last field is always CheckSum(10).
- **BodyLength** is the byte count from the first byte after the SOH that ends field 9, up to and including the SOH before `10=`.
- **CheckSum** is the sum of every byte before `10=`, modulo 256, rendered as exactly three digits.
- `data` fields (e.g. RawData(96), XmlData(213), EncodedText(355)) are preceded by a Length field and **may contain SOH**. They cannot be found by delimiter scanning alone.
- Text is ISO-8859-1 by default. MessageEncoding(347) declares the encoding of `Encoded*` fields.

## Framing

The **framer** finds message boundaries in the connection's receive ring (FR-COD-01). It works on the connection's off-heap receive buffer, where complete messages are always contiguous (see [Core Runtime](05-core-runtime.md#receive-buffer)).

```mermaid
stateDiagram-v2
    [*] --> SeekBegin
    SeekBegin --> ReadBodyLength: found "8=" at field start
    ReadBodyLength --> WaitComplete: parsed "9=<n>␁"
    ReadBodyLength --> Garbled: non-digit / overflow / n > MaxMessageSize
    WaitComplete --> WaitComplete: bytes < prefix + n + 7
    WaitComplete --> Verify: enough bytes
    Verify --> Emit: trailer "10=ddd␁" at expected offset and checksum matches
    Verify --> Garbled: trailer missing or checksum mismatch
    Emit --> SeekBegin
    Garbled --> SeekBegin: skip to next "␁8=FIX" and count garbled_messages
```

Rules:
- **Garbled messages are dropped silently** and do not advance the expected inbound sequence number, as the session specification requires. They are counted and logged with a hex excerpt for diagnosis.
- `MaxMessageSize` (default 64 KiB, configurable) is enforced **as soon as BodyLength is parsed**, before waiting for the body. This prevents memory exhaustion from a hostile peer (NFR-SEC-01).
- **Checksum** is computed 8 bytes at a time with SWAR arithmetic on `long` reads (byte lanes summed with masks and shifts, folded at the end). The optional Vector API module uses `ByteVector.reduceLanes(ADD)` over 32- or 64-byte lanes. `ValidateChecksum=N` (QuickFIX/J key) skips the comparison but never the length parse.
- The framer emits each complete message as an (offset, length) pair. Several messages can be framed from one `recv()` (batching) before any are processed.

## Parsing

Parsing is split into three passes, and each later pass runs only if needed:

| Pass | Work | Needs dictionary | Always? |
|---|---|---|---|
| 1. **Tokenize** | SWAR scan for `=` and SOH; build the flat field array; parse tag integers; skip `data` payloads | Only the set of Length→data tag pairs | Yes |
| 2. **Structure** | Mark header/body/trailer boundaries; resolve repeating groups into spans; build the top-level lookup index | Yes (group tables) | Yes (header-only for unknown MsgTypes) |
| 3. **Validate** | Required fields, types, enums, order, duplicates, group counts | Yes | Configurable |

### Tokenizer

The field index is a set of **preallocated primitive arrays** per connection decode context. There are no objects per field:

```java
// io.turingfix.tagvalue.internal.FieldIndex — allocated once per connection
final int[] tag;          // tag number
final int[] valueOffset;  // from message start
final int[] valueLength;
int count;
```

Algorithm, 8 bytes at a time (**SWAR**, "SIMD within a register"):

1. Read a little-endian `long` from the buffer (`Bytes.getLongLE`, a single intrinsic load).
2. Find SOH (`0x01`) and `=` (`0x3D`) bytes with the classic has-zero-byte trick: `(x ^ pattern) - 0x0101…01 & ~(x ^ pattern) & 0x8080…80`. This gives a bit mask of matching byte lanes.
3. Iterate the matches with `Long.numberOfTrailingZeros` and `x & (x - 1)`. Both are JIT intrinsics (`tzcnt`, `blsr`). Each SOH closes a field whose `=` is the first `=` match after the previous SOH.
4. Parse the tag (1–6 digits) with SWAR digit conversion on the same `long`: subtract `'0'` from every lane, then multiply-and-shift to combine the digits. This is branch-free for the common 1–4 digit tags.
5. If the tag is in the **length-tag set** (a `long[2]` bitmap for tags < 128, a sorted `int[]` above), remember its value. When the paired data tag follows, jump the cursor by the declared length, ignoring delimiters inside the payload, and resume scanning.
6. An optional **Vector API** scanner (`turingfix-simd`, `jdk.incubator.vector`) processes 32 or 64 bytes per step with `ByteVector.compare(EQ, …).toLong()` masks. It is chosen at start-up when the module is present and the CPU supports it; the SWAR path is the default and the reference.

Malformed input produces a precise status (tag missing `=`, empty tag, tag with leading zero, value with SOH for a non-data field, and so on), which the session maps to a Reject with the right SessionRejectReason (see [Validation](#validation)).

The arrays are sized from `TFX.MaxFieldsPerMessage` (default 2,048) when the connection is created, so even large market-data snapshots fit without growth.

### Structure and lookup

- The header ends at the first tag that is not a header field. The trailer starts at tag 93 (SignatureLength), 89 (Signature) or 10. Header fields appearing in the body are an ordering violation (reason 14).
- **Groups:** when a NumInGroup tag defined for the message (or an enclosing group) is seen, the structurer consumes entries. Each entry starts with the delimiter tag and continues while tags belong to the group's allowed-tag bitmap (`long[]`). The result is written into preallocated `int[]` arrays: group start and end field indices, plus entry start indices. Nested groups use an explicit `int[]` stack (max depth 8, configurable).
- **Top-level lookup index:** a small open-addressed hash in an `int[]` (load factor ≤ 0.5, power-of-two size, keyed by tag, value = field index). It covers top-level fields only, so a top-level `find(448)` never returns a party ID from inside a group. It is cleared by a generation counter, not by zeroing, so reset costs O(1). For messages with ≤ 12 top-level fields, lookups scan the `tag[]` array linearly instead, which is faster at that size.
- **No-dictionary mode** (`UseDataDictionary=N`): groups are not resolved. Lookups return the first occurrence of a tag, matching QuickFIX/J behaviour.

### Message view

```java
// io.turingfix.tagvalue.MessageView — one reusable instance per connection
public final class MessageView {
    public Bytes buffer();                              // underlying off-heap bytes
    public int offset();  public int length();          // whole message
    public int msgTypeCode();                           // MsgType packed into an int (1–3 ASCII chars)
    public long seqNum();                               // pre-extracted header fields
    public boolean possDup();
    public boolean has(int tag);
    public CharSequence ascii(int tag);                 // reused AsciiView; precondition: present
    public long longValue(int tag);                     // parse on access; status via ErrorInfo
    public byte byteValue(int tag);
    public Decimal decimal(int tag, Decimal out);       // writes into a caller-owned holder
    public long utcTimestampNanos(int tag);
    public int fieldCount();                            // wire-order iteration by index
    public int tagAt(int i);  public CharSequence valueAt(int i);
    public GroupView group(int numInGroupTag);          // reused flyweight
    // Lifetime: valid until the callback that received it returns.
}
```

Header fields the session layer always needs (34, 43, 49, 56, 52, 97, 122, 115, 128, 1128) are extracted during structuring into primitive fields, so session checks never hash.

## Validation

Validation follows QuickFIX/J semantics and settings exactly, so migrated configurations behave the same (FR-COD-05). Each check maps to the SessionRejectReason(373) the session layer will send.

| Check | Setting (QuickFIX/J key) | Reject reason (373) |
|---|---|---|
| Tag not a positive integer | always | 0 Invalid tag number |
| Required tag missing | `UseDataDictionary` | 1 Required tag missing |
| Tag not defined for this message type | `AllowUnknownMsgFields=N` | 2 Tag not defined for this message type |
| Undefined tag (not in dictionary) | `ValidateUserDefinedFields` (≥5000) / always (<5000) | 3 Undefined tag |
| Tag present with empty value | `ValidateFieldsHaveValues` | 4 Tag specified without a value |
| Value not in enum / out of range | `UseDataDictionary` | 5 Value is incorrect (out of range) for this tag |
| Value not parseable as type | `UseDataDictionary` | 6 Incorrect data format for value |
| CompID mismatch | `CheckCompID` | 9 CompID problem |
| SendingTime outside MaxLatency | `CheckLatency`, `MaxLatency` | 10 SendingTime accuracy problem |
| Unknown MsgType | always | 11 Invalid MsgType |
| Duplicate tag (outside groups) | `UseDataDictionary` | 13 Tag appears more than once |
| Header/body/trailer order | `ValidateFieldsOutOfOrder` | 14 Tag specified out of required order |
| Group entry order / delimiter | `UseDataDictionary` | 15 Repeating group fields out of order |
| NumInGroup ≠ entries | `UseDataDictionary` | 16 Incorrect NumInGroup count for repeating group |
| SOH inside non-data value | always | 17 Non "data" value includes field delimiter |
| Unsupported ApplVerID | FIXT sessions | 18 Invalid/unsupported application version |

Implementation:
- Validation is **table-driven** from precomputed per-message `long[]` bitmaps: allowed tags, required slots, and enum tables (a 256-bit bitmap for single-char enums, a perfect hash over ASCII bytes for string enums).
- Required-field checking is a bitset AND/compare: set bits during structuring, then compare against the message's required mask.
- Type checks are **lazy where safe**. Fields the session does not read are type-checked during validation only if `TFX.ValidateTypes=full` (the default for QuickFIX parity). `TFX.ValidateTypes=accessed` defers checks to first access, which is useful for pass-through routers.
- The first violation stops validation, matching the single reason a Reject can carry. In diagnostic mode all violations are collected for logs.

## Serialisation

### MessageWriter

`MessageWriter` writes directly into the connection's off-heap send buffer.

1. **Reserve a header gap.** BodyLength is unknown until the body is written, so the writer reserves `len("8=FIX.4.4␁9=") + 7` bytes, then writes the body (35, header fields, application fields) straight after the gap.
2. **Close.** When the body is complete, its length is known. The writer renders `8=…␁9=<n>␁` **right-aligned** into the gap, so it ends exactly where the body starts. No copy is needed; the message simply starts a few bytes into the gap.
3. **CheckSum** is accumulated incrementally: every write adds its bytes' sum. Constant segments have precomputed sums. The header prefix sum is added at close, then `10=ddd␁` is appended.
4. The resulting (offset, length) is journaled and written. Unused gap bytes are skipped, because the channel write starts at the message start (`buffer.position(start)`).

Number formatting writes ASCII digits directly into `Bytes` using a two-digit lookup table (`byte[200]`) for integers, and a specialised `Decimal` formatter (mantissa digits plus decimal-point placement). `Long.toString` and `String` are never used.

### Templates

Most outbound flow repeats the same shape: an order entry app sends NewOrderSingles that differ in a handful of fields. A **template** pre-renders everything constant once:

```
[const: "35=D␁49=CLIENT␁56=BROKER␁"] [slot 34] [slot 52] [const: "1=ACC1␁21=1␁"] [slot 11] [slot 54] [slot 38] [slot 44] [const: "40=2␁59=0␁"] [slot 60]
```

Rendering is a sequence of bulk copies (`Bytes.putBytes` from a pre-rendered off-heap block) of constant segments (with precomputed checksum contributions) interleaved with formatted slots. Generated `…Template` classes expose typed setters for slots. Target: **≤ 120 ns** for a NewOrderSingle (FR-COD-06, see [Vision](01-vision-and-goals.md#success-metrics)).

Fixed-width slot mode (`TFX.FixedWidthSlots=Y`, off by default) zero-pads integer slots (for example MsgSeqNum) so the message can be patched in place without re-rendering. Leading zeros are valid for FIX `int`, but some counterparties reject them, hence opt-in.

### Resends

On a ResendRequest the journal supplies the original bytes. The writer re-stamps only PossDupFlag(43)=Y, OrigSendingTime(122) (the old 52) and a new SendingTime(52). It recomputes BodyLength and CheckSum with a single pass, without re-encoding the body.

## Data types

| FIX type | Wire form | Java representation (no allocation) | Notes |
|---|---|---|---|
| int, Length, SeqNum, NumInGroup, TagNum, DayOfMonth | `-?[0-9]+` | `long` / `int` | SWAR parse; overflow is reason 6 |
| float, Qty, Price, PriceOffset, Amt, Percentage | `-?[0-9]*(\.[0-9]*)?` | `Decimal` holder (long mantissa + scale) | Exact; never `double` on the wire path (FR-COD-08) |
| char | one byte | `byte` / generated enum constant | |
| Boolean | `Y` / `N` | `boolean` | |
| String, Country, Currency, Exchange, Language | bytes without SOH | `CharSequence` (reused `AsciiView`) | `…AsString()` allocates, by name |
| MultipleCharValue, MultipleStringValue | space-separated | iterator flyweight over `AsciiView` | |
| MonthYear | `YYYYMM[DD|wN]` | packed `int` | |
| UTCTimestamp | `YYYYMMDD-HH:MM:SS[.sss[sss[sss[sss]]]]` | `long` nanoseconds since epoch | Parses up to picoseconds and truncates to ns (FR-COD-09); no `java.time` objects |
| UTCTimeOnly, UTCDateOnly, LocalMktDate, LocalMktTime | per spec | packed `long` / `int` | |
| TZTimeOnly, TZTimestamp | with `Z` or `±hh[:mm]` | `long` nanos + `int` offset minutes | |
| data, XMLData | raw bytes (length-prefixed) | (offset, length) into `Bytes` | |
| Pattern, Tenor, Reserved* | per spec | `CharSequence` + helpers | Tenor parser (`D5`, `M3`, `Y1`) into packed `int` |

## Performance techniques and budget

| Stage (ExecutionReport, ~200 B, ~25 fields) | Budget | Technique |
|---|---|---|
| Framing + checksum | 25 ns | SWAR byte-sum; BodyLength SWAR parse |
| Tokenize | 90 ns | 8-byte SWAR masks, `numberOfTrailingZeros` iteration, SWAR tags (Vector API optional) |
| Structure + index | 50 ns | `long[]` bitmap membership, `int[]` hash, header primitives |
| Validate (full) | 70 ns | Bitset required check, enum bitmaps |
| **Total decode** | **≤ 250 ns** | Measured in `bench/codec` (JMH) |

Other rules:
- No `String`, `HashMap`, boxing, lambdas or interface calls inside per-field loops. Policies (validation level, scanner flavour) are chosen once per connection, and implementations are `final` classes, so call sites stay monomorphic and C2 inlines them.
- Hot loops are written so that bounds checks on `Bytes` can be hoisted by C2 (a counted loop over a known range). JMH and `-XX:+PrintCompilation` / JITWatch reviews confirm it for each tracked benchmark.
- Each optimisation has a simple reference implementation, and the two are compared by jqwik property tests on millions of random messages ([Testing and Compliance](16-testing-and-compliance.md)).
