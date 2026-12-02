# ADR-0007: Implement TuringFix in Java 21+ with a zero-GC design

- **Status:** Accepted (supersedes [ADR-0001](0001-language-cpp20.md))
- **Date:** 2026-12-02
- **Drivers:** G1, G2, G3, G7, NFR-DET-01..03, NFR-POR-01..02

## Context

ADR-0001 chose C++20. The project owner has decided that TuringFix will be a **Java** engine with a **zero-GC** steady state. The reasons:

- The largest open-source FIX user base is **QuickFIX/J**. A Java engine with QuickFIX/J-compatible configuration and a migration shim reaches those users directly.
- Most buy-side and many sell-side trading platforms are JVM-based. A Java engine integrates without JNI or a separate process.
- Zero-GC Java is proven in production trading: Aeron, Artio, Chronicle and the LMAX exchange reach low-microsecond latency with careful, allocation-free code.

The JDK baseline must be widely deployable today **and** keep working as the JDK removes old escape hatches. In particular, the memory-access methods of `sun.misc.Unsafe` warn by default from JDK 24 and are planned to throw by default from JDK 26 (JEP 471, JEP 498).

## Options considered

1. **Java 21 LTS baseline, standard APIs only.** VarHandles over direct `ByteBuffer`s on 21; FFM `MemorySegment` on 22+ (multi-release JAR); no `sun.misc.Unsafe`.
   - *Pros:* runs on every JDK from 21 upwards with no special flags; future-proof.
   - *Cons:* VarHandle code is a little more verbose than Unsafe; some bounds checks must be hoisted by the JIT (verified with benchmarks).
2. **Java 21 baseline using Agrona `UnsafeBuffer`.**
   - *Pros:* proven, fast, less code to write.
   - *Cons:* Agrona 2.4+ needs `--add-opens java.base/jdk.internal.misc`; ties the engine to internal JDK APIs on their way out.
3. **Java 25 baseline (FFM everywhere).**
   - *Pros:* cleanest code.
   - *Cons:* excludes the many firms still standardised on Java 21 in 2026.

## Decision

- **Language:** Java, **baseline Java 21 LTS**, tested on 21, 25 and the latest JDK. Built as a **multi-release JAR**: the Java 21 code path uses VarHandles, and the Java 22+ path uses the FFM API (`MemorySegment`, `Arena`, mapped segments).
- **Zero GC:** after warm-up, the engine allocates **no objects** on shard threads, in steady state, for every supported feature that is not explicitly marked as allocating (see [ADR-0008](0008-zero-gc-programming-model.md)).
- **No `sun.misc.Unsafe`** and no `--add-opens` requirements in the engine. Optional modules (for example the Vector API scanner) may require `--add-modules`, and are off by default.
- **JVM:** HotSpot (C2) is the reference. GraalVM JIT is tested; native-image is out of scope for 1.0.

## Consequences

- All C++-specific design choices are reworked for Java: CMake → Gradle; double-mapped rings → off-heap linear rings with compaction; OpenSSL/kTLS → JDK `SSLEngine`; TCPDirect/io_uring → post-1.0 via FFM downcalls (Java 22+).
- Latency targets are restated for a JVM ([Vision and Goals](../01-vision-and-goals.md#success-metrics)). The engine's own share of latency rises somewhat compared with C++, but it stays far below QuickFIX/J's.
- Proving zero GC is a first-class test concern: allocation-counting tests per thread, and test and benchmark runs under the **Epsilon GC** (a no-op collector). Under Epsilon any steady-state allocation eventually exhausts the heap and fails the run.
