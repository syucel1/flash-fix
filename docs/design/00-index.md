# TuringFix Design

> **TuringFix — FIX at machine speed.**
> A low-latency FIX engine in modern C++. It is fully compliant with the FIX standards a QuickFIX user expects, and it adds the FIX Trading Community's binary stack (SBE, SOFH, FIXP) for smaller, faster messages.

This is the design documentation for TuringFix. It is written **before** any code and evolves in small, reviewable commits. Every requirement, decision and test target is numbered, so the implementation can trace back to it.

## How to read these documents

| If you want to… | Start with |
|---|---|
| Understand why the project exists | [Vision and Goals](01-vision-and-goals.md) |
| See exactly which FIX specifications are supported | [FIX Standards Support Matrix](03-fix-standards-support.md) |
| Get the big picture of the engine | [Architecture Overview](04-architecture-overview.md) |
| Know how a message is parsed or built | [Tagvalue Codec](07-tagvalue-codec.md), [Binary Stack](10-binary-stack-sbe-sofh-fixp.md) |
| Review session correctness | [Session Layer](08-session-layer.md), [Persistence and Recovery](09-persistence-and-recovery.md) |
| Write an application on TuringFix | [Application API](14-application-api.md), [Configuration](13-configuration.md) |
| Know how quality and speed are proven | [Testing and Compliance](16-testing-and-compliance.md), [Performance Engineering](17-performance-engineering.md) |
| See the delivery plan | [Implementation Roadmap](roadmap/implementation-roadmap.md) |
| Understand a past decision | [Architecture Decision Records](adr/README.md) |

## Document set

| # | Document | Status |
|---|---|---|
| 01 | [Vision and Goals](01-vision-and-goals.md) | draft v1 |
| 02 | [Requirements](02-requirements.md) | draft v1 |
| 03 | [FIX Standards Support Matrix](03-fix-standards-support.md) | draft v1 |
| 04 | [Architecture Overview](04-architecture-overview.md) | draft v1 |
| 05 | [Core Runtime](05-core-runtime.md) | draft v1 |
| 06 | [Dictionaries and Code Generation](06-dictionary-and-codegen.md) | draft v1 |
| 07 | [Tagvalue Codec](07-tagvalue-codec.md) | draft v1 |
| 08 | [Session Layer](08-session-layer.md) | draft v1 |
| 09 | [Persistence and Recovery](09-persistence-and-recovery.md) | draft v1 |
| 10 | [Binary Stack: SBE, SOFH and FIXP](10-binary-stack-sbe-sofh-fixp.md) | draft v1 |
| 11 | [Transport and I/O](11-transport-and-io.md) | draft v1 |
| 12 | [Security](12-security.md) | draft v1 |
| 13 | [Configuration](13-configuration.md) | draft v1 |
| 14 | [Application API](14-application-api.md) | draft v1 |
| 15 | [Observability and Metrics](15-observability-and-metrics.md) | draft v1 |
| 16 | [Testing and Compliance](16-testing-and-compliance.md) | draft v1 |
| 17 | [Performance Engineering and Benchmarks](17-performance-engineering.md) | draft v1 |
| 18 | [Build, Packaging and Repository Layout](18-build-and-repository-layout.md) | draft v1 |
| — | [Implementation Roadmap](roadmap/implementation-roadmap.md) | draft v1 |
| — | [Architecture Decision Records](adr/README.md) | 6 ADRs |
| — | [Glossary](appendix/glossary.md) · [References](appendix/references.md) | draft v1 |

## Design commit plan

The design is delivered in eight commits. Commit 1 lays out the skeleton, and each of the next seven fills in and refines one area.

| Commit | Scope |
|---|---|
| 1 | Skeleton: document tree, outlines, ADR process, documentation build (HTML site and PDF) |
| 2 | Vision, requirements, FIX standards support matrix, glossary |
| 3 | Architecture overview, core runtime, build and repository layout, foundational ADRs |
| 4 | Dictionaries and code generation, tagvalue codec |
| 5 | Session layer, persistence and recovery |
| 6 | Binary stack (SBE, SOFH, FIXP), transport and I/O, security |
| 7 | Configuration, application API, observability and metrics |
| 8 | Testing and compliance, performance engineering, implementation roadmap, references |

## Design status

All design documents are at **draft v1**: complete enough to start implementation milestone M1. They will keep evolving through review and implementation. Changes to accepted decisions go through new ADRs, and changes to requirements keep their IDs stable.

## Building these documents

The Markdown under `docs/design/` is the source of truth. The HTML site (`docs/site/`) and the PDF (`docs/pdf/TuringFix-Design.pdf`) are generated from it:

```bash
python3 tools/docs/build_docs.py          # site + PDF
python3 tools/docs/build_docs.py --no-pdf # site only
```

You need pandoc 3.x, the Mermaid CLI (`npm i -g @mermaid-js/mermaid-cli`) and Google Chrome or Chromium. Open `docs/site/index.html` in a browser for the navigable version.
