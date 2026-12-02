# TuringFix Design

<div class="hero">
<div class="hero-title">FIX at <span>machine speed</span>.</div>
<p>A low-latency, zero-GC FIX engine for Java 21+. It is fully compliant with the FIX standards a QuickFIX/J user expects, and it adds the FIX Trading Community's binary stack (SBE, SOFH, FIXP) for smaller, faster messages.</p>
<p>This is the design, written before any code and evolving in small, reviewable commits. Every requirement, decision and test target is numbered, so the implementation can trace back to it.</p>
<div class="pills"><span class="pill">Java 21+ LTS</span><span class="pill">Zero GC</span><span class="pill">FIX 4.0 – 5.0 SP2 · FIXT 1.1 · FIX Latest</span><span class="pill">SBE · SOFH · FIXP</span><span class="pill">QuickFIX/J compatible</span><span class="pill">ISO 3531-3 conformance</span></div>
</div>

<div class="cards">
<a class="card" href="01-vision-and-goals.md"><div class="card-k">Start here</div><div class="card-t">Vision and goals</div><div class="card-d">Why TuringFix exists, the targets, and how it compares with other engines.</div></a>
<a class="card" href="04-architecture-overview.md"><div class="card-k">Big picture</div><div class="card-t">Architecture</div><div class="card-d">Stacked layers, modules, threads and how a message flows through them.</div></a>
<a class="card" href="20-sequence-diagrams.md"><div class="card-k">Step by step</div><div class="card-t">Sequence diagrams</div><div class="card-d">Order round trip, gaps and resends, logon, logout, crash recovery and more.</div></a>
<a class="card" href="19-connections-initiator-acceptor.md"><div class="card-k">Connectivity</div><div class="card-t">Initiator &amp; acceptor</div><div class="card-d">How sessions connect, get identified, handed to a shard and logged on.</div></a>
<a class="card" href="03-fix-standards-support.md"><div class="card-k">Compliance</div><div class="card-t">Standards matrix</div><div class="card-d">Every FIX version and standard supported, plus the QuickFIX parity checklist.</div></a>
<a class="card" href="08-session-layer.md"><div class="card-k">Correctness</div><div class="card-t">Session layer</div><div class="card-d">The state machine, sequence numbers, resends and recovery.</div></a>
<a class="card" href="17-performance-engineering.md"><div class="card-k">Speed</div><div class="card-t">Performance</div><div class="card-d">Latency budget, techniques and how every claim is measured.</div></a>
<a class="card" href="roadmap/implementation-roadmap.md"><div class="card-k">Delivery</div><div class="card-t">Roadmap</div><div class="card-d">Ten milestones and 57 commits from first line of code to 1.0.</div></a>
</div>

## How to read these documents

| If you want to… | Start with |
|---|---|
| Understand why the project exists | [Vision and Goals](01-vision-and-goals.md) |
| See exactly which FIX specifications are supported | [FIX Standards Support Matrix](03-fix-standards-support.md) |
| Get the big picture of the engine | [Architecture Overview](04-architecture-overview.md) |
| See how connections are made and accepted | [Connections: Initiator and Acceptor](19-connections-initiator-acceptor.md) |
| Follow a scenario step by step | [Sequence Diagram Catalogue](20-sequence-diagrams.md) |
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
| 19 | [Connections: Initiator and Acceptor](19-connections-initiator-acceptor.md) | draft v1 |
| 20 | [Sequence Diagram Catalogue](20-sequence-diagrams.md) | draft v1 |
| — | [Implementation Roadmap](roadmap/implementation-roadmap.md) | draft v1 |
| — | [Architecture Decision Records](adr/README.md) | 6 ADRs |
| — | [Glossary](appendix/glossary.md) · [References](appendix/references.md) | draft v1 |

## Design commit plan

The design was delivered in eight commits: commit 1 laid out the skeleton, and each of the next seven filled in and refined one area. Two review follow-ups then improved readability and diagrams, and commits 11–15 moved the design from C++ to Java with a zero-GC steady state.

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
| 9 | Restyled design site: dark theme, navigation, theme-aware diagrams |
| 10 | Stacked architecture, component interactions, initiator/acceptor and sequence diagrams |
| 11–15 | Switch to Java 21+ with a zero-GC design (ADR-0007 to ADR-0009) and rework of every affected page |

## Design status

All design documents are at **draft v1**: complete enough to start implementation milestone M1. They will keep evolving through review and implementation. Changes to accepted decisions go through new ADRs, and changes to requirements keep their IDs stable.

## Building these documents

The Markdown under `docs/design/` is the source of truth. The HTML site (`docs/site/`) and the PDF (`docs/pdf/TuringFix-Design.pdf`) are generated from it:

```bash
python3 tools/docs/build_docs.py          # site + PDF
python3 tools/docs/build_docs.py --no-pdf # site only
```

You need pandoc 3.x, the Mermaid CLI (`npm i -g @mermaid-js/mermaid-cli`) and Google Chrome or Chromium. Open `docs/site/index.html` in a browser for the navigable version.
