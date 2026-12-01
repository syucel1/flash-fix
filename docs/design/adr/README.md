# Architecture Decision Records

An Architecture Decision Record (ADR) captures one significant decision: the context, the options considered, the decision itself and its consequences. ADRs are **immutable once accepted**. A later decision supersedes an earlier one by adding a new ADR, never by rewriting the old one.

## When to write an ADR

Write an ADR when a decision:

- is expensive to reverse (language, wire formats, threading model, on-disk formats, public API shape)
- trades one requirement against another (for example latency vs. portability)
- would otherwise be re-argued in code review

## Lifecycle

`Proposed` → `Accepted` → (optionally) `Superseded by ADR-NNNN` or `Deprecated`.

## Template

```markdown
# ADR-NNNN: <decision in a few words>

- **Status:** Proposed | Accepted | Superseded by ADR-XXXX
- **Date:** YYYY-MM-DD
- **Drivers:** requirement IDs this decision serves (e.g. NFR-LAT-01)

## Context
What forces are at play? What constraints apply?

## Options considered
1. Option A: pros / cons
2. Option B: pros / cons

## Decision
The option chosen, stated plainly.

## Consequences
What becomes easier, what becomes harder, and what follow-up work is needed.
```

## Index

| ADR | Title | Status |
|---|---|---|
| [ADR-0001](0001-language-cpp20.md) | Implement TuringFix in C++20 | Accepted |
| [ADR-0002](0002-shard-per-core-threading.md) | Shard-per-core, run-to-completion threading | Accepted |
| [ADR-0003](0003-one-schema-two-wire-stacks.md) | One schema IR, two wire stacks | Accepted |
| [ADR-0004](0004-error-handling.md) | Error handling without exceptions on the hot path | Accepted |
| [ADR-0005](0005-licence.md) | Licence | Proposed |
| [ADR-0006](0006-dependencies.md) | Minimal, pinned third-party dependencies | Accepted |
