# Vision and Goals

> **Status:** draft v2 (Java rework, design commit 11)

## Problem statement

FIX is the common language of electronic trading. Almost every buy-side firm, broker, exchange and venue speaks it. On the JVM, which runs a large share of trading platforms, the choice of engine is usually one of these:

1. **QuickFIX/J.** Complete, free and very widely used, but designed around an object-per-field message model, `String` maps and lock-protected sessions. It allocates heavily per message, so latency is dominated by garbage collection and copying. Tail latency is unpredictable under load.
2. **Artio** (open source, Apache-2.0). Zero-GC and fast, but built as an engine/library pair over Aeron, which brings an architectural style and operational footprint of its own. Its API and configuration are unlike QuickFIX/J's.
3. **Commercial engines** (Chronicle FIX, OnixS Java, B2BITS FIX Antenna Java, …). Fast and supported, but closed, licensed per deployment, and each with a proprietary API.

There is a gap: **an open, QuickFIX/J-compatible Java engine with a zero-GC steady state**, which also speaks the FIX Trading Community's modern high-performance standards (SBE, SOFH, FIXP) natively, and proves both its compliance and its speed with public, reproducible evidence.

## Vision

> **TuringFix is the FIX engine a QuickFIX/J team can switch to in days, and then never see a GC pause from again.**

TuringFix is:

- **Complete.** Every FIX version and session profile QuickFIX/J supports, with the same settings vocabulary and a source-level migration shim.
- **Zero-GC by construction.** No allocation on the hot path after warm-up, no locks, and no copies between socket and application. Predictable tail latency, not just a good median.
- **Future-proof Java.** Java 21 LTS baseline; standard JDK APIs only (VarHandles, then the Foreign Function & Memory API). No `sun.misc.Unsafe`, no `--add-opens`.
- **Modern in standards.** One schema drives both classic tagvalue and the binary stack (SBE + SOFH + FIXP). Applications are written once and run on either.
- **Provably correct.** Compliance is demonstrated by an executable conformance suite (ISO 3531-3 session test cases plus the QuickFIX acceptance scenarios), run in CI on every commit.
- **Measured, not claimed.** A public, reproducible benchmark harness compares TuringFix with QuickFIX/J, Artio and Philadelphia. It publishes full latency distributions **and GC counts**.

## Goals

| ID | Goal | How we will know |
|---|---|---|
| G1 | **QuickFIX/J feature parity** for the session layer, application versions, validation, persistence and configuration | Parity checklist in [FIX Standards Support Matrix](03-fix-standards-support.md) is 100% green |
| G2 | **≥ 10× lower latency than QuickFIX/J**, application-to-wire, same JVM, hardware and message | Benchmark suite `bench/e2e`, p50 and p99 |
| G3 | **Zero GC in steady state, deterministic tail**: no GC events during a 1-hour steady-state run; p99.9 within 4× of p50 | GC MXBean counts, Epsilon-GC runs, HdrHistogram output (coordinated-omission-corrected) |
| G4 | **Smaller messages without leaving the standards**: native SBE/SOFH/FIXP, generated from the same schema as tagvalue | Wire-size report per message type; FIXP conformance scenarios |
| G5 | **Provable compliance**: all mandatory ISO 3531-3 test cases and the QuickFIX acceptance suite pass | CI conformance job |
| G6 | **High assurance**: ≥ 90% line and ≥ 80% branch coverage on core modules; continuous fuzzing of every decoder | JaCoCo report; Jazzer corpus growth |
| G7 | **Easy adoption**: QuickFIX/J-compatible settings files and a source-level `quickfix.*` migration shim | QuickFIX/J example apps run on the shim with minimal changes |
| G8 | **Operable in production**: journal, admin interface (CLI + JMX), metrics, JFR events, log decoder | Operations runbook exercised in soak tests |

## Non-goals

These are out of scope for 1.0. Some may return as post-1.0 features (see the [Implementation Roadmap](roadmap/implementation-roadmap.md)).

- **An order management system, matching engine or algo framework.** TuringFix moves FIX messages; business logic belongs to the application.
- **A FIX router or hub with a rules engine.** Possible later as a separate product built on the engine.
- **FIXML, FIX JSON, GPB or ASN.1 encodings on the hot path.** Possibly offered later for tooling and post-trade use.
- **FAST market-data decoding.** Legacy, largely replaced by SBE. Post-1.0 candidate.
- **Kernel-bypass native transports (TCPDirect, ef_vi, io_uring) in 1.0.** Solarflare/AMD Onload works transparently with the JVM. Native transports via FFM downcalls (Java 22+) are post-1.0.
- **GraalVM native-image builds.** Post-1.0 candidate.
- **Non-JVM language bindings.** JVM languages (Kotlin, Scala) use the Java API directly.

## Success metrics

Headline targets for the 1.0 release, measured with the methodology in [Performance Engineering](17-performance-engineering.md) on HotSpot C2, after warm-up:

| Metric | Target | Reference point |
|---|---|---|
| Tagvalue decode + validate, ExecutionReport (~200 bytes), single core | **≤ 250 ns** | QuickFIX/J: several µs plus allocation per message |
| Tagvalue encode from template, NewOrderSingle | **≤ 120 ns** | — |
| SBE decode, NewOrderSingle | **≤ 40 ns** | — |
| Application-to-wire latency, kernel TCP | p50 **≤ 2 µs**, p99 **≤ 6 µs** | QuickFIX C++ p50 ≈ 7.3 µs (Onload, published benchmark) |
| Application-to-wire latency, Onload | p50 **≤ 1 µs**, p99 **≤ 3 µs** | Artio-class |
| Heap allocation on shard threads after warm-up | **0 bytes / message** | Verified by `AllocationGuard` and Epsilon-GC runs |
| GC events during a 1-hour steady-state benchmark | **0** | — |
| Throughput, one session, loopback | **≥ 1 M msg/s** | QuickFIX/J: well below |
| ISO 3531-3 mandatory test cases | **100% pass** | — |
| Line / branch coverage (core modules) | **≥ 90% / ≥ 80%** | — |
| Code size at 1.0 | **≈ 40K lines** (source + tests + tools) | See roadmap budget |

These targets are hypotheses to be validated. If one proves unrealistic, the design records the measured reason in an ADR and revises it. Targets are never silently dropped.

## Positioning against existing engines

| | QuickFIX/J | Artio | Philadelphia | Commercial Java | **TuringFix** |
|---|---|---|---|---|---|
| Language | Java | Java | Java | Java | **Java 21+** |
| FIX 4.0–5.0 SP2 + FIXT | ✓ | ✓ | ✓ | ✓ | **✓** |
| Zero-GC steady state | ✗ | ✓ | ✓ (codec) | ✓ | **✓ (verified in CI)** |
| No `sun.misc.Unsafe` / `--add-opens` | ✓ | ✗ (via Agrona) | ✓ | varies | **✓** |
| QuickFIX/J-compatible settings + API shim | — | ✗ | ✗ | ✗ | **✓** |
| SBE + FIXP | ✗ | ✓ (venue-specific) | ✗ | add-on | **✓ (schema-driven)** |
| Orchestra input | ✗ | ✗ | ✗ | some | **✓** |
| Executable conformance suite | acceptance tests | partial | ✗ | private | **ISO 3531-3 + acceptance** |
| Public reproducible benchmarks with GC counts | ✗ | partial | partial | vendor-run | **✓** |
| Licence | QuickFIX licence | Apache-2.0 | Apache-2.0 | commercial | **Apache-2.0 (proposed)** |

## Guiding principles

1. **Standards first.** When we want something faster or smaller, we look for the FIX standard that already does it (SBE, FIXP, SOFH, Orchestra) before inventing anything.
2. **Garbage is a bug.** Any steady-state allocation on a shard thread is a defect with a failing test, not a tuning issue ([ADR-0008](adr/0008-zero-gc-programming-model.md)).
3. **Standard JDK only.** No internal or deprecated JDK APIs. If the JDK cannot do it safely, it is optional, isolated and documented.
4. **The hot path is sacred.** No allocation, no locks, no syscalls except the I/O itself, no exceptions, no megamorphic calls in tight loops. Anything else moves off-thread.
5. **Correctness is executable.** A requirement without a test does not exist. Every session rule in the spec maps to a conformance scenario.
6. **Measure everything; trust nothing.** Every performance claim links to a benchmark, its JVM flags, hardware and raw histogram.
7. **Familiar outside, clever inside.** The public API and settings should feel like QuickFIX/J; the cleverness lives beneath them.
8. **Small, reviewable steps.** Design and implementation land in small commits, each building, tested and documented.
