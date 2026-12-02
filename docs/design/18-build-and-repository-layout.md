# Build, Packaging and Repository Layout

> **Status:** draft v2 (Java rework, design commit 12)\
> **Satisfies:** NFR-POR-01..03, NFR-MNT-01..03, NFR-SEC-03, ADR-0007, ADR-0009

## Toolchain

| Item | Baseline | Notes |
|---|---|---|
| Language | Java 21 (`--release 21`) | Java 22+ source set for the FFM implementation (multi-release JAR) ([ADR-0007](adr/0007-language-java-zero-gc.md)) |
| JDKs in CI | 21, 25 and the latest GA (currently 26) | Temurin builds; GraalVM JIT as an extra job |
| Build | Gradle (Kotlin DSL) with the wrapper | Version catalog `gradle/libs.versions.toml`, convention plugins in `build-logic/` |
| Code generation | `io.turingfix.codegen` Gradle plugin (built in-repo) | Output under `build/generated/`, never committed |
| Formatting and lint | Spotless (google-java-format), Error Prone, ArchUnit | Hot-path rules from [ADR-0008](adr/0008-zero-gc-programming-model.md) |
| Coverage | JaCoCo | See [Testing and Compliance](16-testing-and-compliance.md) |
| Benchmarks | JMH (Gradle JMH plugin) | Separate `bench` source sets |

### Gradle tasks

| Task | Purpose |
|---|---|
| `./gradlew build` | Compile, generate, unit + property + conformance tests, coverage gates, lint |
| `./gradlew epsilonTest` | Integration tests under `-XX:+UseEpsilonGC` (zero-allocation proof) |
| `./gradlew jcstress` | Concurrency stress tests for rings and hand-offs |
| `./gradlew fuzz` | Jazzer fuzz targets (short run; long runs in nightly CI) |
| `./gradlew jmh` | Micro-benchmarks |
| `./gradlew e2eBench` | End-to-end benchmark harness (`tfxbench`) |
| `./gradlew docs` | Rebuild this design site and PDF (wraps `tools/docs/build_docs.py`) |
| `./gradlew publishToMavenLocal` | Local publishing of all modules |

## Repository layout

```
turing-fix/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml           # version catalog (pinned)
├── gradle/verification-metadata.xml    # dependency checksums
├── build-logic/                        # convention plugins: java-library, hot-path lint, jmh, publishing
├── turingfix-core/
│   └── src/main/java  src/main/java22  src/test/java  src/jmh/java
├── turingfix-dict/
├── turingfix-codegen/                  # generator + Gradle plugin
├── turingfix-tagvalue/
├── turingfix-sbe/
├── turingfix-session/
├── turingfix-fixp/
├── turingfix-store/
├── turingfix-transport/
├── turingfix-obs/
├── turingfix-engine/
├── turingfix-compat-qfj/               # QuickFIX/J migration shim
├── turingfix-simd/                     # optional Vector API tokenizer
├── turingfix-dictionaries/             # generated message flyweights per FIX version (fix40 … fix50sp2, fixlatest)
├── spec/
│   ├── quickfix/                       # FIX40.xml … FIX50SP2.xml, FIXT11.xml (QuickFIX/J dictionaries)
│   ├── orchestra/                      # FIX Latest Orchestra repository
│   ├── sbe/                            # generated + venue SBE schemas
│   └── dialects/                       # example custom dialect overlays
├── tools/
│   ├── tfxlog/  tfxadmin/  tfxsim/  tfxbench/   # CLI tools (picocli)
│   └── docs/                           # documentation build
├── tests/
│   ├── conformance/                    # ISO 3531-3 and FIXP scenario suites (YAML) + runner
│   ├── acceptance/                     # QuickFIX .def scenarios + runner
│   ├── interop/                        # in-process QuickFIX/J peers
│   ├── integration/                    # multi-session, crash recovery, Epsilon-GC runs
│   └── soak/                           # long-running chaos tests
├── examples/                           # tradeclient, executor, ordermatch, dualstack, qfj-port
├── docs/
│   └── design/  site/  pdf/            # this documentation
└── .github/workflows/                  # CI pipelines
```

Rules:
- Each module has `src/main/java` (Java 21) and, where needed, `src/main/java22` (FFM implementation), packaged as a multi-release JAR.
- Every module has a `module-info.java`. Only API packages are exported; `…internal` packages are not.
- Unit tests live next to the module (`src/test/java`). Cross-module suites live under `tests/`. Every test names the requirement IDs it verifies (`@Requirement("FR-COD-03")`).

## Dependencies

Full rationale is in [ADR-0009](adr/0009-off-heap-memory-and-dependencies.md).

| Dependency | Used by | Scope | Licence |
|---|---|---|---|
| JDK only (StAX, NIO, `SSLEngine`, VarHandles, FFM) | All core modules | runtime | — |
| HdrHistogram | `turingfix-obs` optional histogram backend | optional runtime | BSD-2 / CC0 |
| QuickFIX/J (`quickfixj-core`) | `turingfix-compat-qfj`, interop tests, comparison benchmarks | optional runtime / test | QuickFIX licence (BSD-style) |
| JUnit 5, AssertJ | tests | test | EPL-2.0 / Apache-2.0 |
| jqwik | property tests | test | EPL-2.0 |
| Jazzer | fuzzing | test | Apache-2.0 |
| jcstress | concurrency tests | test | GPL-2.0 with Classpath Exception (test tool only, not distributed) |
| JMH | benchmarks | bench | GPL-2.0 with Classpath Exception (bench only, not distributed) |
| ArchUnit, Error Prone | lint | build | Apache-2.0 |
| picocli | CLI tools | tools | Apache-2.0 |

The core runtime modules have **no third-party runtime dependencies**.

## Build options

Gradle properties (`-P…` or `gradle.properties`):

| Property | Default | Effect |
|---|---|---|
| `tfx.fixVersions` | `all` | Restrict generated dictionaries (e.g. `FIX44,FIX50SP2`) to cut build time |
| `tfx.withSimd` | `false` | Build the Vector API module (needs `--add-modules jdk.incubator.vector` at runtime) |
| `tfx.withQfjCompat` | `true` | Build the QuickFIX/J shim |
| `tfx.testJdks` | `21,25` | JDKs for the test matrix (toolchains) |
| `tfx.epsilonHeap` | `256m` | Heap size for Epsilon-GC test runs |

## Packaging

- **Maven Central** artifacts under the group `io.turingfix` (one per module), plus a BOM (`turingfix-bom`) to align versions.
- **Multi-release JARs** with a Java 22+ FFM implementation of `Bytes` and mapped journals.
- **Tool distribution:** a zip/tar with `bin/tfxlog`, `bin/tfxadmin`, `bin/tfxsim` and `bin/tfxbench`, using the user's JDK.
- **Versioning:** SemVer. The public API is the exported packages. Wire formats, the journal format and settings keys are versioned separately and documented.
- Every release publishes an **SBOM** (CycloneDX via the Gradle plugin), signed artefacts, a conformance report and a benchmark report.

## Coding standards

- Effective Java plus the zero-GC rules of [ADR-0008](adr/0008-zero-gc-programming-model.md), enforced on classes marked `@HotPath`:
  - no allocation outside constructors and pools; no boxing, autoboxing, varargs, capturing lambdas, streams or iterators
  - no `String` concatenation or `String.format`; text through `AsciiView` and pre-rendered bytes
  - no `synchronized`, `java.util.concurrent` locks or blocking calls
  - `final` classes and methods by default (helps C2 inline); megamorphic call sites are avoided in per-field loops
- Naming: standard Java conventions; constants `UPPER_SNAKE`; packages `io.turingfix.<module>[.internal]`.
- Every exported type and method has Javadoc, and the API reference is generated in CI. `-Xdoclint` is on.
