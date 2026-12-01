# Tagvalue Codec

> **Status:** draft v1 (design commit 4)\
> **Satisfies:** FR-COD-01..10, NFR-LAT-01, NFR-DET-01, NFR-SEC-01, NFR-REL-02

The tagvalue codec (`tfx_tagvalue`) turns bytes into validated, zero-copy message views and builds outbound messages directly into the send buffer. It is the most latency-critical code in TuringFix. The budget is **≤ 150 ns** to decode and validate a ~200-byte ExecutionReport (NFR-LAT-01).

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

The **framer** finds message boundaries in the connection's receive ring (FR-COD-01). It works on a contiguous span thanks to the mirrored ring (see [Core Runtime](05-core-runtime.md#receive-buffer)).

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
- **Checksum** is computed with SIMD horizontal byte sums (`_mm256_sad_epu8` on AVX2, `vaddlvq_u8` on NEON): about 1 cycle per 32 bytes. `ValidateLengthAndChecksum=N` (QuickFIX key) skips the comparison but never the length parse.
- The framer emits each complete message as a span. Several messages can be framed from one `recv()` (batching) before any are processed.

## Parsing

Parsing is split into three passes, and each later pass runs only if needed:

| Pass | Work | Needs dictionary | Always? |
|---|---|---|---|
| 1. **Tokenize** | SIMD scan for `=` and SOH; build the flat field array; parse tag integers; skip `data` payloads | Only the set of Length→data tag pairs | Yes |
| 2. **Structure** | Mark header/body/trailer boundaries; resolve repeating groups into spans; build the top-level lookup index | Yes (group tables) | Yes (header-only for unknown MsgTypes) |
| 3. **Validate** | Required fields, types, enums, order, duplicates, group counts | Yes | Configurable |

### Tokenizer

```cpp
struct FieldRef {              // 12 bytes, 5 per cache line
    uint32_t tag;
    uint32_t value_offset;     // from message start
    uint32_t value_length;
};
```

Algorithm, per 64-byte block (AVX-512) or two 32-byte halves (AVX2):

1. Compare the block against `'='` and `0x01`, giving two 64-bit masks.
2. Iterate the SOH mask with `tzcnt`/`blsr`. Each SOH closes a field whose `=` is the first set bit in the `=` mask after the previous SOH.
3. Parse the tag (1–6 digits) with **SWAR**: load 8 bytes, subtract `'0'`, multiply-and-shift to combine digits. This is branch-free for the common 1–4 digit tags.
4. If the tag is in the **length-tag set** (a 128-bit bitmap for tags < 128, a sorted array above), remember its value. When the paired data tag follows, jump the cursor by the declared length, ignoring SOH and `=` bits inside the payload, and resume SIMD scanning from the new position.
5. A scalar fallback handles the tail and non-SIMD targets. The SIMD implementation is chosen once at start-up from CPUID or HWCAP (NFR-POR-03).

Malformed input produces a precise `Error` (tag missing `=`, empty tag, tag with leading zero, value with SOH for a non-data field, and so on), which the session maps to a Reject with the right SessionRejectReason (see [Validation](#validation)).

The field array is an `InlineVector<FieldRef, 128>` inside a per-connection decode context. Messages with more fields (large market-data snapshots, allocation instructions) spill into a slab from the shard's `SlabPool`, which is pre-reserved and never `malloc`ed.

### Structure and lookup

- The header ends at the first tag that is not a header field. The trailer starts at tag 93 (SignatureLength), 89 (Signature) or 10. Header fields appearing in the body are an ordering violation (reason 14).
- **Groups:** when a NumInGroup tag defined for the message (or an enclosing group) is seen, the structurer consumes entries. Each entry starts with the delimiter tag and continues while tags belong to the group's allowed-tag bitmap. The result is a `GroupSpan{num_in_group_index, first_field, end_field, entry_starts[]}`. Nested groups recurse with an explicit stack (max depth 8, configurable).
- **Top-level lookup index:** a tiny open-addressed hash (load factor ≤ 0.5, power-of-two size, keyed by tag) built over top-level fields only. Group interiors are excluded, so a top-level `find(448)` never returns a party ID from inside a group. For messages with ≤ 12 top-level fields, lookups use a linear SIMD compare over the tag column instead.
- **No-dictionary mode** (`UseDataDictionary=N`): groups are not resolved. Lookups return the first occurrence of a tag, matching QuickFIX behaviour.

### Message view

```cpp
namespace tfx::tv {
class MessageView {
public:
    std::span<const std::byte> raw() const noexcept;             // whole message bytes
    MsgType               msg_type() const noexcept;
    SeqNum                seq_num()  const noexcept;             // pre-extracted header fields
    std::string_view      begin_string() const noexcept;
    bool                  has(Tag t) const noexcept;
    std::string_view      get_string(Tag t) const noexcept;      // precondition: present (validated)
    Expected<int64_t>     get_int(Tag t) const noexcept;
    Expected<Decimal>     get_decimal(Tag t) const noexcept;
    std::optional<std::string_view> find(Tag t) const noexcept;
    GroupView             group(Tag num_in_group) const noexcept;
    FieldIterator         begin() const noexcept;                // wire order, including groups
    // Lifetime: valid until the callback that received it returns.
};
}
```

Header fields the session layer always needs (34, 43, 49, 56, 52, 97, 122, 115, 128, 1128) are extracted during structuring into fixed slots, so session checks never hash.

## Validation

Validation follows QuickFIX semantics and settings exactly, so migrated configurations behave the same (FR-COD-05). Each check maps to the SessionRejectReason(373) the session layer will send.

| Check | Setting (QuickFIX key) | Reject reason (373) |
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
- Validation is **table-driven** from precomputed per-message bitmaps: allowed tags, required slots, and enum tables (a 256-bit bitmap for single-char enums, a perfect hash for string enums).
- Required-field checking is a bitset AND/compare: set bits during structuring, then compare against the message's required mask.
- Type checks are **lazy where safe**. Fields the session does not read are type-checked during validation only if `TFX.ValidateTypes=full` (the default for QuickFIX parity). `TFX.ValidateTypes=accessed` defers checks to first access, which is useful for pass-through routers.
- The first violation stops validation, matching the single reason a Reject can carry. In diagnostic mode all violations are collected for logs.

## Serialisation

### MessageWriter

`MessageWriter` writes directly into the connection's send ring.

1. **Reserve a header gap.** BodyLength is unknown until the body is written, so the writer reserves `len("8=FIX.4.4␁9=") + 7` bytes, then writes the body (35, header fields, application fields) straight after the gap.
2. **Close.** When the body is complete, its length is known. The writer renders `8=…␁9=<n>␁` **right-aligned** into the gap so it ends exactly where the body starts. No `memmove` is needed; the message simply starts a few bytes into the gap.
3. **CheckSum** is accumulated incrementally: every write adds its bytes' sum. Constant segments have precomputed sums. The header prefix sum is added at close, then `10=ddd␁` is appended.
4. The resulting span is journaled and written. Unused gap bytes are skipped by the transport, which writes from the message start.

Number formatting uses two-digit lookup tables (integers) and a specialised `Decimal` formatter (mantissa digits plus decimal point placement, with no trailing zeros unless the field's precision requires them).

### Templates

Most outbound flow repeats the same shape: an order entry app sends NewOrderSingles that differ in a handful of fields. A **template** pre-renders everything constant once:

```
[const: "35=D␁49=CLIENT␁56=BROKER␁"] [slot 34] [slot 52] [const: "1=ACC1␁21=1␁"] [slot 11] [slot 54] [slot 38] [slot 44] [const: "40=2␁59=0␁"] [slot 60]
```

Rendering is a sequence of `memcpy`s of constant segments (with precomputed checksum contributions) interleaved with formatted slots. Generated `…Template` classes expose typed setters for slots. Target: **≤ 80 ns** for a NewOrderSingle (FR-COD-06, see [Vision](01-vision-and-goals.md#success-metrics)).

Fixed-width slot mode (`TFX.FixedWidthSlots=Y`, off by default) zero-pads integer slots (for example MsgSeqNum) so the message can be patched in place without re-rendering. Leading zeros are valid for FIX `int`, but some counterparties reject them, hence opt-in.

### Resends

On a ResendRequest the journal supplies the original bytes. The writer re-stamps only PossDupFlag(43)=Y, OrigSendingTime(122) (the old 52) and a new SendingTime(52). It recomputes BodyLength and CheckSum with a single pass, without re-encoding the body.

## Data types

| FIX type | Wire form | C++ representation | Notes |
|---|---|---|---|
| int, Length, SeqNum, NumInGroup, TagNum, DayOfMonth | `-?[0-9]+` | `int64_t` / `uint32_t` | SWAR parse; overflow is reason 6 |
| float, Qty, Price, PriceOffset, Amt, Percentage | `-?[0-9]*(\.[0-9]*)?` | `tfx::Decimal` (64-bit mantissa + exponent) | Exact; never `double` on the wire path (FR-COD-08) |
| char | one byte | `char` / generated enum | |
| Boolean | `Y` / `N` | `bool` | |
| String, Country, Currency, Exchange, Language | bytes without SOH | `std::string_view` | |
| MultipleCharValue, MultipleStringValue | space-separated | iterator over `string_view` | |
| MonthYear | `YYYYMM[DD|wN]` | `MonthYear` | |
| UTCTimestamp | `YYYYMMDD-HH:MM:SS[.sss[sss[sss[sss]]]]` | `UtcTimestamp` (ns since epoch, int64) | Parses up to picoseconds and truncates to ns (FR-COD-09) |
| UTCTimeOnly, UTCDateOnly, LocalMktDate, LocalMktTime | per spec | `TimeOfDay`, `Date` | |
| TZTimeOnly, TZTimestamp | with `Z` or `±hh[:mm]` | `TzTimestamp` | |
| data, XMLData | raw bytes (length-prefixed) | `std::span<const std::byte>` | |
| Pattern, Tenor, Reserved* | per spec | `string_view` + helpers | Tenor parser (`D5`, `M3`, `Y1`) |

## Performance techniques and budget

| Stage (ExecutionReport, ~200 B, ~25 fields) | Budget | Technique |
|---|---|---|
| Framing + checksum | 15 ns | SIMD byte-sum; BodyLength SWAR parse |
| Tokenize | 50 ns | 64-byte SIMD masks, `tzcnt` iteration, SWAR tags |
| Structure + index | 25 ns | Bitmap membership, tiny hash, header slots |
| Validate (full) | 40 ns | Bitset required check, enum bitmaps |
| **Total decode** | **≤ 130–150 ns** | Measured in `bench/codec_decode` |

Other rules:
- No `std::string`, `std::map` or virtual calls in the codec. Policies (validation level, SIMD flavour) are template parameters or a single function-pointer table resolved at start-up.
- Branch hints only where benchmarks justify them. The fuzz corpus doubles as a "pathological input" benchmark, so slow paths stay bounded.
- Each optimisation has a scalar reference implementation, and the two are compared by property tests on millions of random messages ([Testing and Compliance](16-testing-and-compliance.md)).
