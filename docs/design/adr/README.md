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
| — | _No ADRs yet. The foundational decisions arrive in design commit 3._ | — |
