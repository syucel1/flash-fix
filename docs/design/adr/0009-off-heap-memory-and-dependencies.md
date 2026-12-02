# ADR-0009: Off-heap memory through standard JDK APIs; minimal dependencies

- **Status:** Accepted (supersedes [ADR-0006](0006-dependencies.md))
- **Date:** 2026-12-02
- **Drivers:** NFR-DET-01, NFR-POR-01, NFR-SEC-03

## Context

A zero-GC engine keeps receive buffers, send buffers, journals and rings **off-heap**, so their size does not burden the collector and they can be memory-mapped. Historically Java libraries did this with `sun.misc.Unsafe` (often via Agrona). That path is closing: warnings by default since JDK 24, deny by default planned for JDK 26, removal after that.

## Decision

- **Memory abstraction:** `io.turingfix.core.buffer.Bytes`, a small final-class API (`getByte/putByte`, `getInt/putIntLE`, `getLong`, bulk copy, ASCII helpers) with two implementations, selected at class-load time from a multi-release JAR:
  - **Java 21:** direct `ByteBuffer` + `MethodHandles.byteBufferViewVarHandle` (little- and big-endian views). Standard, JIT-intrinsified.
  - **Java 22+:** `java.lang.foreign.MemorySegment` with `ValueLayout` accessors; memory from shared or confined `Arena`s; journal segments from `FileChannel.map(…, Arena)`.
- **Bounds checks** stay on (safety). Hot loops are written so C2 can hoist them; benchmarks confirm it.
- **Runtime dependencies:** **none** for the core libraries (`core`, `codec`, `session`, `store`, `transport`, `engine`). XML dictionary parsing uses the JDK's StAX parser at start-up only.
- **Optional modules:**
  - `turingfix-obs-hdr`: HdrHistogram (BSD-2, pure Java). An in-house fixed-bucket histogram is the default.
  - `turingfix-simd`: needs `jdk.incubator.vector`.
  - `turingfix-compat-qfj`: QuickFIX/J API shim, depends on QuickFIX/J's `quickfixj-core` interfaces.
- **Test and tool dependencies:** JUnit 5, jqwik, JMH, jcstress, Jazzer, ArchUnit, picocli (tools).
- Versions are pinned in a Gradle version catalog with dependency verification (`gradle/verification-metadata.xml`, SHA-256).

## Consequences

- TuringFix runs on stock JDKs 21+ with **no `--add-opens` and no Unsafe warnings**.
- More in-house code (buffers, rings, collections) than an Agrona-based design; offset by full control and no dependency on internal JDK APIs.
- Agrona remains a useful *reference* for algorithms (rings, collections), credited in the references.
