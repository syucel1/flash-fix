# ADR-0005: Licence

- **Status:** Proposed (owner decision pending)
- **Date:** 2026-12-01
- **Drivers:** G7 (adoption), constraint on dependency licences

## Context

The licence decides who can adopt TuringFix and whether a commercial path (support, enterprise features) remains open. Trading firms' legal teams usually approve permissive licences quickly and often reject copyleft for linked libraries.

## Options considered

1. **Apache-2.0.** Permissive, with an explicit patent grant; widely approved in finance (used by Artio and Philadelphia).
2. **MIT or BSD.** Permissive but no patent grant.
3. **LGPL-3.0** (Fix8). Copyleft obligations for modified library code; often a legal hurdle in finance.
4. **Dual licence** (AGPL + commercial). Maximises commercial leverage, but heavily restricts adoption.

## Decision (proposed)

**Apache-2.0** for the engine, tools and generated code, unless the project owner chooses otherwise before the first code commit. Generated code carries no licence restriction beyond that of its input dictionaries.

## Consequences

- All dependencies must be Apache-2.0 compatible (see [ADR-0006](0006-dependencies.md)).
- A `LICENSE` and `NOTICE` file are added in the first implementation commit, once the owner confirms.
