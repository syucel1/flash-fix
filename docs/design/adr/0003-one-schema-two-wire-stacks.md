# ADR-0003: One schema IR, two wire stacks

- **Status:** Accepted (language-neutral; still applies with Java)
- **Date:** 2026-12-01
- **Drivers:** G4, FR-DIC-01..06, FR-BIN-01..05, FR-COD-01..07

## Context

The goal is "smaller messages and faster decoding, but fully compliant with the FIX specifications". Tagvalue syntax is fixed by ISO 3531-1, so a compact proprietary variant would not be compliant. The FIX Trading Community already standardises a high-performance stack: SBE (encoding), SOFH (framing) and FIXP (session), all designed to carry FIX semantics. Venues such as CME (iLink 3) and B3 already use it.

## Options considered

1. **Tagvalue only, optimised to the limit.** Fully compliant and simplest, but message size cannot shrink and decode cost has a floor (variable-length ASCII scan).
2. **Proprietary compact encoding.** Smallest possible, but non-standard: no counterparty speaks it, and it contradicts the compliance goal.
3. **Tagvalue + FIX standard binary stack, both generated from one schema.** Compliant in both modes. The application sees the same typed message API, and the wire format is chosen per session.

## Decision

Adopt **option 3**. Both QuickFIX XML dictionaries and FIX Orchestra files load into one **Internal Representation (IR)**. `ffxgen` generates from the IR:

- tagvalue field and message accessors and builders,
- SBE message schemas and flyweight codecs (SBE ids = FIX tag numbers; semantic types preserved),
- a common typed facade so application code is wire-agnostic.

## Consequences

- The IR must model the union of tagvalue and SBE concepts: presence, fixed-length char arrays, var-data, group block lengths and schema versioning.
- An SBE schema generated from a FIX dictionary needs layout choices (field order, fixed sizes, nullable sentinels). These are captured in a small overlay file per message set (`*.sbe-layout.yaml`), defaulting to sensible rules.
- FIXP and SBE become first-class citizens tested to the same standard as tagvalue, which expands the conformance suite.
- Venue-specific SBE schemas (CME, B3) are consumed directly from the venue XML and do not need to originate from a FIX dictionary.
