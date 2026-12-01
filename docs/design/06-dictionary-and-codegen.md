# Dictionaries and Code Generation

> **Status:** draft v1 (design commit 4)\
> **Satisfies:** FR-DIC-01..07, FR-API-05, ADR-0003

Everything TuringFix knows about FIX messages comes from machine-readable metadata. This page describes how that metadata is loaded, normalised into one **Internal Representation (IR)**, and turned into both generated C++ code and runtime dictionaries.

```mermaid
flowchart LR
    QF["QuickFIX XML<br/>FIX40…FIX50SP2, FIXT11"] --> L1["QuickFIX loader"]
    OR["Orchestra XML<br/>FIX Latest, venue RoE"] --> L2["Orchestra loader"]
    OV["Dialect overlays<br/>(*.overlay.xml)"] --> M
    L1 --> M["Merge + normalise"]
    L2 --> M
    M --> IR[("IR")]
    IR --> G1["tfxgen: C++ fields, enums, views, builders, dispatch"]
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

```cpp
namespace tfx::dict {
struct Field     { uint32_t tag; NameId name; DataType type; CodeSetId codes; uint16_t max_len; FieldFlags flags; };
struct CodeSet   { NameId name; DataType type; std::span<const Code> codes; };
struct Member    { MemberKind kind; uint32_t ref; Presence presence; };   // field | component | group
struct Group     { uint32_t num_in_group_tag; uint32_t delimiter_tag; std::span<const Member> members; };
struct Component { NameId name; std::span<const Member> members; };
struct Message   { MsgType type; NameId name; Category cat; std::span<const Member> members; ScenarioId scenario; };
struct Dictionary {
    VersionInfo version;          // BeginString, ApplVerID, EP, provenance
    std::span<const Field> fields;        // sorted by tag
    std::span<const Message> messages;    // sorted by MsgType
    // derived indices, see below
};
}
```

### Derived indices (computed once)

| Index | Purpose | Structure |
|---|---|---|
| `tag → Field` | Field lookup during validation | Dense array for tags < 10,000; sorted array + binary search above |
| `MsgType → Message` | Dispatch | Perfect hash over 1–3 char MsgTypes (FIX 5.0 SP2 has ~150) |
| `(Message, tag) → MemberInfo` | Required/allowed check, group entry | Per-message flat tag bitmap + small hash for user-defined fields |
| Flattened required set per message | Missing-required detection | Bitset over member slot indices |
| Group delimiter table | Group parsing | Per group: delimiter tag, allowed-tag bitmap, nested groups |

Header and trailer are modelled as components shared by every message. Components are **flattened** into messages for runtime checks (QuickFIX does the same), but kept nested in generated APIs for readability.

### Validation of the IR itself

Loaders reject inconsistent dictionaries with a precise error and location. Checks include: duplicate tags or names; groups without a delimiter; a field used in a group before the delimiter; unknown type names; enum values that do not match the field type; and conflicting overlays. These checks run in `tfxgen` at build time, so a bad dialect fails the build rather than production.

## Generated artefacts

`tfxgen` emits one header-only library per dictionary (`tfx_gen_fix44`, …) into the build tree.

| Artefact | Example | Purpose |
|---|---|---|
| Field tags | `fix44::tag::ClOrdID = 11` | Constants |
| Field traits | `FieldTraits<fix44::tag::Price>` → `Decimal` | Compile-time type mapping |
| Enums | `enum class fix44::Side : char { Buy='1', Sell='2', … }` with `to_string`/`parse` | Type-safe values |
| Message views | `fix44::NewOrderSingleView v{msg}; v.cl_ord_id(); v.price();` | Zero-copy typed read access |
| Group views | `for (auto party : v.parties()) party.party_id();` | Iteration without allocation |
| Builders | `fix44::NewOrderSingleBuilder b{writer}; b.cl_ord_id(id).side(Side::Buy)…` | Typed construction into a `MessageWriter` |
| Templates | `fix44::NewOrderSingleTemplate` with pre-rendered constant fields | Fastest send path (see [Tagvalue Codec](07-tagvalue-codec.md#templates)) |
| Dispatcher | `fix44::Dispatcher<Handler>` → `handler.on(NewOrderSingleView)` | Generated "message cracker" (FR-API-05) |
| Static validator tables | `constexpr` bitmaps per message | Validation without a runtime dictionary |
| SBE schema | `fix44.sbe.xml` | Binary stack (see [Binary Stack](10-binary-stack-sbe-sofh-fixp.md)) |

### Generated view example

```cpp
// Generated (abridged): include/turingfix/gen/fix44/new_order_single.hpp
namespace tfx::fix44 {
class NewOrderSingleView {
public:
    explicit NewOrderSingleView(const tv::MessageView& m) noexcept : m_(m) {}
    [[nodiscard]] std::string_view  cl_ord_id() const noexcept { return m_.get_string(tag::ClOrdID); }
    [[nodiscard]] Side              side()      const noexcept { return Side{m_.get_char(tag::Side)}; }
    [[nodiscard]] std::optional<Decimal> price() const noexcept { return m_.find_decimal(tag::Price); }
    [[nodiscard]] PartiesGroupView  parties()   const noexcept { return PartiesGroupView{m_, 453}; }
    // … one accessor per field; required fields return values, optional fields return std::optional
private:
    const tv::MessageView& m_;
};
}
```

Required fields return plain values because validation has already guaranteed their presence. Optional fields return `std::optional`, which costs no allocation.

### Generator design

- Implemented in C++ in `tools/tfxgen`, reusing the IR loaders. One code path means generation and runtime can never disagree.
- Templates for output are plain C++ string builders (no template engine dependency).
- Output is **deterministic** (sorted, stable formatting) so generated code diffs are reviewable and builds are reproducible.
- CMake integration: `tfx_generate(TARGET my_dialect DICTIONARY spec/FIX44.xml OVERLAYS spec/dialects/acme.overlay.xml NAMESPACE acme)`.
- Build-time cost control: the `TFX_FIX_VERSIONS` option restricts which standard dictionaries are generated.

## Runtime dictionaries (FR-DIC-07)

Generic tools (log decoder, simulator, admin console) and dynamically configured sessions need validation without generated code. The IR is serialised to a compact binary `.tfxd` file: a memory-mappable, position-independent image of the IR plus indices. It loads in microseconds and is checked by version and hash. Validation runs from the same table layout the generated code uses, so generated and runtime validation are **behaviourally identical**. A property test compares them on random messages.

## Custom dialects

| Need | Mechanism |
|---|---|
| Add user-defined fields (tag ≥ 5000) | Overlay `<field>` |
| Extend or restrict enums | Overlay `<value>`, `restrict="Y"` |
| Add or tighten fields in a message | Overlay `<message>` with `required` / `presence` |
| Add a whole new message type | Overlay `<message msgtype="U1">` |
| Venue with an Orchestra file | Load the venue Orchestra directly; overlays still apply |
| Tolerate unknown fields at runtime | Session settings `AllowUnknownMsgFields`, `ValidateUserDefinedFields` (QuickFIX semantics) |
