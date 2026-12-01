# Vision and Goals

> **Status:** draft v1 (design commit 2)

## Problem statement

FIX is the common language of electronic trading. Almost every buy-side firm, broker, exchange and venue speaks it, usually through one of two kinds of engine:

1. **Open-source engines, led by QuickFIX** (C++, Java, .NET, Go). They are complete, well understood and free, but they were designed in an era of object-per-field messages, string maps and lock-protected shared state. Published benchmarks consistently put QuickFIX C++ at roughly **5–10 µs** application-to-wire latency and a few hundred thousand messages per second per session. Commercial engines on the same hardware are often **10× faster**.
2. **Commercial low-latency engines** (OnixS, B2BITS FIX Antenna, Chronicle FIX and others). They are fast but closed and licensed per deployment, and each comes with its own proprietary API.

Between them there is a gap: **no open, QuickFIX-complete engine that is designed from the ground up for low latency**, and that also speaks the FIX Trading Community's modern high-performance standards (SBE, SOFH, FIXP) natively rather than through venue-specific add-ons.

Newer open-source projects show that the speed is reachable (llfix, NexusFix, hffix, Artio, Philadelphia). But each covers only part of the problem: a parser without a session layer, a JVM-only gateway, a subset of message types, or an engine without a public compliance story.

## Vision

> **TuringFix is the FIX engine you would choose even if you didn't need it to be fast, and the one you must choose when you do.**

TuringFix is:

- **Complete.** Every FIX version and session profile QuickFIX supports, with the same configuration vocabulary, so a QuickFIX user can migrate in days.
- **Fast by construction.** No allocation, no locks and no copies on the hot path, with predictable tail latency rather than just a good median.
- **Modern in standards.** One schema drives both classic tagvalue and the binary stack (SBE + SOFH + FIXP). Applications are written once and run on either.
- **Provably correct.** Compliance is demonstrated by an executable conformance suite (ISO 3531-3 session test cases plus the QuickFIX acceptance scenarios), run in CI on every commit.
- **Measured, not claimed.** A public, reproducible benchmark harness compares TuringFix with QuickFIX and other engines and publishes full latency distributions.

## Goals

| ID | Goal | How we will know |
|---|---|---|
| G1 | **QuickFIX feature parity** for the session layer, application versions, validation, persistence and configuration | Parity checklist in [FIX Standards Support Matrix](03-fix-standards-support.md) is 100% green |
| G2 | **≥10× lower latency than QuickFIX C++** application-to-wire, on the same hardware and message | Benchmark suite `bench/e2e`, p50 and p99 |
| G3 | **Deterministic tail**: p99.9 within 3× of p50 under steady load | HdrHistogram output, coordinated-omission-corrected |
| G4 | **Smaller messages without leaving the standards**: native SBE/SOFH/FIXP, generated from the same schema as tagvalue | Wire-size report per message type; FIXP conformance scenarios |
| G5 | **Provable compliance**: all mandatory ISO 3531-3 test cases and the QuickFIX acceptance suite pass | CI conformance job |
| G6 | **High assurance**: ≥90% line and ≥80% branch coverage on core modules; continuous fuzzing of every decoder | Coverage report; fuzz corpus growth |
| G7 | **Easy adoption**: QuickFIX-compatible settings files and a migration shim for the `Application` interface | Example apps ported from QuickFIX with minimal diff |
| G8 | **Operable in production**: binary journal, admin interface, metrics, log decoder | Operations runbook exercised in soak tests |

## Non-goals

These are out of scope for 1.0. Some may return as post-1.0 features (see the [Implementation Roadmap](roadmap/implementation-roadmap.md)).

- **An order management system, matching engine or algo framework.** TuringFix moves FIX messages; business logic belongs to the application.
- **A FIX router or hub with a rules engine** (FIXEdge-style). Possible later as a separate product built on the engine.
- **FIXML, FIX JSON, GPB or ASN.1 encodings on the hot path.** Possibly offered later for tooling and post-trade use; not latency-critical.
- **FAST market-data decoding.** Legacy, and largely replaced by SBE at major venues. Post-1.0 candidate.
- **FPGA offload.** The design keeps the session layer separable so offload stays possible, but it is not built.
- **Language bindings** (Python, Java, .NET). Post-1.0, through a C ABI.
- **Guaranteed binary compatibility with QuickFIX's C++ API.** We provide a source-level migration shim, not ABI compatibility.

## Success metrics

Headline targets for the 1.0 release, measured with the methodology in [Performance Engineering](17-performance-engineering.md):

| Metric | Target | Reference point |
|---|---|---|
| Tagvalue decode, ExecutionReport (~200 bytes), single core | **≤ 150 ns** | QuickFIX ≈ 730 ns; NexusFix ≈ 246 ns |
| Tagvalue encode, NewOrderSingle from template | **≤ 80 ns** | Fix8 ≈ 1.2 µs |
| SBE decode, NewOrderSingle | **≤ 25 ns** | — |
| Application-to-wire latency, kernel TCP | p50 **≤ 1.5 µs**, p99 **≤ 4 µs** | QuickFIX p50 ≈ 7.3 µs (Onload) |
| Application-to-wire latency, kernel bypass | p50 **≤ 500 ns**, p99 **≤ 2 µs** | llfix p50 ≈ 0.57 µs |
| Hot-path heap allocations after warm-up | **0** | Verified by allocation-counting tests |
| Throughput, one session, loopback | **≥ 1 M msg/s** | QuickFIX ≈ 0.2 M msg/s |
| ISO 3531-3 mandatory test cases | **100% pass** | — |
| Line / branch coverage (core libraries) | **≥ 90% / ≥ 80%** | — |
| Code size at 1.0 | **≈ 40K lines** (source + tests + tools) | See roadmap budget |

These targets are hypotheses to be validated. If a target proves unrealistic, the design records the measured reason in an ADR and revises it. Targets are never silently dropped.

## Positioning against existing engines

| | QuickFIX | Artio | Fix8 | llfix / NexusFix | Commercial C++ | **TuringFix** |
|---|---|---|---|---|---|---|
| Language | C++ / Java / .NET / Go | Java | C++ | C++ | C++ | **C++20** |
| FIX 4.0–5.0 SP2 + FIXT | ✓ | ✓ | ✓ | partial | ✓ | **✓** |
| SBE + FIXP | ✗ | ✓ (venue-specific) | ✗ | ✗ | add-on | **✓ (schema-driven)** |
| Orchestra input | ✗ | ✗ | ✗ | ✗ | some | **✓** |
| Zero-allocation hot path | ✗ | ✓ | partial | ✓ | ✓ | **✓** |
| Executable conformance suite | acceptance tests | partial | partial | ✗ | private | **ISO 3531-3 + acceptance** |
| Public reproducible benchmarks | ✗ | partial | ✓ | ✓ | vendor-run | **✓** |
| Licence | BSD-style | Apache-2.0 | LGPL | MIT / other | commercial | **Apache-2.0 (proposed)** |

## Guiding principles

1. **Standards first.** When we want something faster or smaller, we look for the FIX standard that already does it (SBE, FIXP, SOFH, Orchestra) before inventing anything.
2. **Pay only for what you use.** Validation depth, persistence and logging are configurable per session, and their costs are documented.
3. **The hot path is sacred.** No allocation, no locks, no syscalls except the I/O itself, no exceptions, no virtual dispatch in tight loops. Anything else is moved off-thread.
4. **Correctness is executable.** A requirement without a test does not exist. Every session rule in the spec maps to a conformance scenario.
5. **Measure everything; trust nothing.** Every performance claim links to a benchmark, its hardware and its raw histogram.
6. **Boring interfaces, clever internals.** The public API should feel familiar to a QuickFIX developer; the cleverness lives beneath it.
7. **Small, reviewable steps.** Design and implementation land in small commits, each building, tested and documented.
