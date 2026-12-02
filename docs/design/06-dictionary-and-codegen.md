# Dictionaries and Code Generation

> **Status:** draft v2 (Java rework, design commit 13)\
> **Satisfies:** FR-DIC-01..07, FR-API-05, ADR-0003

Everything TuringFix knows about FIX messages comes from machine-readable metadata. This page describes how that metadata is loaded, normalised into one **Internal Representation (IR)**, and turned into both generated Java code and runtime dictionaries.

```mermaid
flowchart LR
    QF["QuickFIX XML<br/>FIX40…FIX50SP2, FIXT11"] --> L1["QuickFIX loader"]
    OR["Orchestra XML<br/>FIX Latest, venue RoE"] --> L2["Orchestra loader"]
    OV["Dialect overlays<br/>(*.overlay.xml)"] --> M
    L1 --> M["Merge + normalise"]
    L2 --> M
    M --> IR[("IR")]
    IR --> G1["tfxgen: Java fields, enums, flyweights, builders, dispatch"]
    IR --> G2["tfxgen: SBE schema (+ layout overlay)"]
    IR --> RD["Runtime dictionary (binary .tfxd)"]
    G2 --> G3["tfxgen: SBE flyweight codecs"]
```

## Inputs

### QuickFIX XML dictionaries (FR-DIC-01)

The de-facto format, with elements `<fix major minor servicepack type>`, `<header>`, `<trailer>`, `<messages>`, `<components>`, `<fields>`. TuringFix accepts the same files QuickFIX ships (`FIX40.xml` … `FIX50SP2.xml`, `FIXT11.xml`) without modification. Rules carried over:

- `required="Y"` on fields, components and groups.
- A `<group>`'s **first child is the delimiter field**. Its order is significant.
- `<value enum description>` define code sets. Fields without values accept any value of the type.
- FIX 5.0+ splits the transport dictionary (FIXT11) from the application dictionary. Both are loaded and linked by ApplVerID.

### FIX Orchestra (FR-DIC-02)

Orchestra 1.0 repositories (for example the FIX Latest file published by the FIX Trading Community) provide richer metadata. TuringFix imports:

| Orchestra element | IR mapping |
|---|---|
| `fixr:datatypes` | IR datatypes, including the mapping to SBE primitive types |
| `fixr:codeSets` / `fixr:code` | Enum (code set) with names, values, sort order and pedigree |
| `fixr:fields` | Field (id = tag, name, type or code set, length constraints) |
| `fixr:components` | Component (ordered members, presence) |
| `fixr:groups` | Group (numInGroup id, members) |
| `fixr:messages` / `fixr:structure` | Message structure per scenario |
| `presence` (`required`, `optional`, `forbidden`, `ignored`, `constant`) | Presence; `constant` becomes a template constant |
| `fixr:rule` with Score expressions | Kept as text (`conditional_rules`), not enforced in 1.0 |
| `fixr:actors`, `fixr:flows`, workflows | Kept for documentation only in 1.0 |
| `scenario` attribute | Messages with non-base scenarios become distinct IR message variants (e.g. `ExecutionReport@Fill`) |

### Dialect overlays (FR-DIC-05)

Counterparty specifics are expressed as an **overlay** applied on top of a base dictionary, instead of forking a 10,000-line XML file:

```xml
<!-- spec/dialects/acme-broker.overlay.xml -->
<overlay base="FIX.4.4" name="acme">
  <field number="9001" name="AcmeStrategyId" type="STRING"/>
  <field number="40" name="OrdType">            <!-- extend an enum -->
    <value enum="Z" description="ACME_PEGGED"/>
  </field>
  <message name="NewOrderSingle" msgtype="D">
    <field name="AcmeStrategyId" required="Y"/>  <!-- add -->
    <field name="Account" required="Y"/>         <!-- tighten -->
    <field name="SettlType" presence="forbidden"/>
  </message>
</overlay>
```

## Internal representation (IR)

The IR is a compact, immutable, indexed model, built once at start-up or at code-generation time.

```java
// io.turingfix.dict — immutable after loading; held in flat primitive arrays for cache locality
public final class Dictionary {
    final VersionInfo version;        // BeginString, ApplVerID, EP, provenance
    final int[]  fieldTags;           // sorted
    final byte[] fieldTypes;          // DataType ordinal per field
    final int[]  fieldCodeSet;        // index into codeSets, or -1
    final int[]  fieldMaxLength;
    final CodeSet[] codeSets;         // values as pre-encoded ASCII bytes
    final MessageDef[] messages;      // sorted by MsgType
    // derived indices, see below
}
public record MessageDef(byte[] msgType, String name, Category category, Member[] members, int scenario) {}
public record Member(MemberKind kind, int ref, Presence presence) {}   // field | component | group
public record GroupDef(int numInGroupTag, int delimiterTag, Member[] members) {}
```

### Derived indices (computed once)

| Index | Purpose | Structure |
|---|---|---|
| `tag → Field` | Field lookup during validation | Dense array for tags < 10,000; sorted array + binary search above |
| `MsgType → Message` | Dispatch | Perfect hash over 1–3 char MsgTypes (FIX 5.0 SP2 has ~150) |
| `(Message, tag) → MemberInfo` | Required/allowed check, group entry | Per-message flat tag bitmap + small hash for user-defined fields |
| Flattened required set per message | Missing-required detection | Bitset over member slot indices |
| Group delimiter table | Group parsing | Per group: delimiter tag, allowed-tag bitmap, nested groups |

Header and trailer are modelled as components shared by every message. Components are **flattened** into messages for runtime checks (QuickFIX/J does the same), but kept nested in generated APIs for readability.

### Validation of the IR itself

Loaders reject inconsistent dictionaries with a precise error and location. Checks include: duplicate tags or names; groups without a delimiter; a field used in a group before the delimiter; unknown type names; enum values that do not match the field type; and conflicting overlays. These checks run in `tfxgen` at build time, so a bad dialect fails the build rather than production.

## Generated artefacts

The code generator emits one Java module per dictionary (for example `turingfix-fix44`, package `io.turingfix.fix44`) into the build tree.

| Artefact | Example | Purpose |
|---|---|---|
| Field tags | `Tags.CL_ORD_ID = 11` | `static final int` constants |
| Enums | `Side.BUY` (`byte` code `'1'`) with `Side.decode(byte)` | Type-safe values without allocation (constants, never created per message) |
| Message flyweights | `NewOrderSingleDecoder d = …; d.clOrdId(); d.price(decimal);` | Zero-copy typed read access |
| Group flyweights | `PartiesDecoder p = d.parties(); while (p.next()) { p.partyId(); }` | Iteration without allocation (the group decoder is a reused flyweight) |
| Builders | `NewOrderSingleEncoder e = …; e.clOrdId(id).side(Side.BUY)…` | Typed construction into a `MessageWriter` |
| Templates | `NewOrderSingleTemplate` with pre-rendered constant fields | Fastest send path (see [Tagvalue Codec](07-tagvalue-codec.md#templates)) |
| Dispatcher | `Fix44Dispatcher.dispatch(view, handler)` → `handler.onNewOrderSingle(decoder)` | Generated "message cracker" (FR-API-05) |
| Static validator tables | `long[]` bitmaps per message in `static final` arrays | Validation without a runtime dictionary |
| SBE schema | `fix44.sbe.xml` | Binary stack (see [Binary Stack](10-binary-stack-sbe-sofh-fixp.md)) |

### Generated flyweight example

```java
// Generated (abridged): io/turingfix/fix44/NewOrderSingleDecoder.java
public final class NewOrderSingleDecoder {
    private MessageView m;                                   // re-pointed per message, never reallocated
    private final PartiesDecoder parties = new PartiesDecoder();

    public NewOrderSingleDecoder wrap(MessageView view) { this.m = view; return this; }

    public CharSequence clOrdId()          { return m.ascii(Tags.CL_ORD_ID); }   // reused AsciiView
    public Side side()                     { return Side.decode(m.byteValue(Tags.SIDE)); }
    public boolean hasPrice()              { return m.has(Tags.PRICE); }
    public Decimal price(Decimal out)      { return m.decimal(Tags.PRICE, out); } // caller-owned holder
    public long orderQtyMantissa()         { return m.decimalMantissa(Tags.ORDER_QTY); }
    public PartiesDecoder parties()        { return parties.wrap(m, Tags.NO_PARTY_IDS); }
    // … one accessor per field. Optional fields have hasX(); no Optional<T>, no boxing.
}
```

Required fields need no `hasX()` check, because validation has already guaranteed their presence. Text accessors return a **reused** `AsciiView`. It is valid until the next call on the same decoder or the end of the callback, whichever comes first; `clOrdIdAsString()` exists for code that needs a `String` and accepts the allocation.

### Generator design

- Implemented in Java in `turingfix-codegen`, reusing the IR loaders. One code path means generation and runtime can never disagree.
- Output is written with a small in-house Java source writer (no template-engine dependency).
- Output is **deterministic** (sorted, stable formatting), so generated code diffs are reviewable and builds are reproducible.
- **Gradle plugin:**

```kotlin
plugins { id("io.turingfix.codegen") }
turingfix {
    dictionary("acme") {
        source.set(file("spec/quickfix/FIX44.xml"))
        overlays.from("spec/dialects/acme.overlay.xml")
        packageName.set("com.acme.fix")
        sbeSchema.set(true)          // also derive an SBE schema + flyweights
    }
}
```

- Build-time cost control: the `tfx.fixVersions` property restricts which standard dictionaries are generated.

## Runtime dictionaries (FR-DIC-07)

Generic tools (log decoder, simulator, admin console) and dynamically configured sessions need validation without generated code. The IR is serialised to a compact binary `.tfxd` file: a memory-mappable, position-independent image of the IR plus indices. It loads in microseconds and is checked by version and hash. Validation runs from the same table layout the generated code uses, so generated and runtime validation are **behaviourally identical**. A jqwik property test compares them on random messages.

## Custom dialects

| Need | Mechanism |
|---|---|
| Add user-defined fields (tag ≥ 5000) | Overlay `<field>` |
| Extend or restrict enums | Overlay `<value>`, `restrict="Y"` |
| Add or tighten fields in a message | Overlay `<message>` with `required` / `presence` |
| Add a whole new message type | Overlay `<message msgtype="U1">` |
| Venue with an Orchestra file | Load the venue Orchestra directly; overlays still apply |
| Tolerate unknown fields at runtime | Session settings `AllowUnknownMsgFields`, `ValidateUserDefinedFields` (QuickFIX/J semantics) |
