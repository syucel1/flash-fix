# References

> **Status:** draft v2 (Java rework, design commit 15)

## FIX standards

| Standard | Where |
|---|---|
| FIX Technical Standards overview (session, encodings, framing, security, Orchestra) | https://fixtrading.org/?p=57503 |
| FIX TagValue Encoding (ISO 3531-1:2022) | https://www.fixtrading.org/?p=57547 · https://www.iso.org/standard/81510.html |
| FIX Session Layer (ISO 3531-2) | https://www.fixtrading.org/?p=57539 |
| FIX Session Layer Test Cases (ISO 3531-3:2022) | https://www.fixtrading.org/?p=59109 · https://www.iso.org/standard/81512.html |
| Simple Binary Encoding (SBE) 1.0 / 2.0 RC2; ISO/IEC SBE (2025) | https://www.fixtrading.org/standards/sbe/ · https://github.com/FIXTradingCommunity/fix-simple-binary-encoding |
| FIX Performance Session Layer (FIXP) 1.1 | https://www.fixtrading.org/standards/fixp · https://github.com/FIXTradingCommunity/fixp-specification |
| Simple Open Framing Header (SOFH) | https://www.fixtrading.org/?p=57543 · https://github.com/FIXTradingCommunity/fix-simple-open-framing-header |
| FIX-over-TLS (FIXS) | https://www.fixtrading.org/standards/fixs/ |
| FIX Orchestra 1.0 (1.1 RC2) | https://www.fixtrading.org/?p=57523 · https://github.com/FIXTradingCommunity/fix-orchestra |
| FIX Latest (application layer) | https://fixtrading.org/?p=57503 (links to the FIX Latest online specification) |
| FAST 1.1 | https://www.fixtrading.org/?p=12536 |
| FIXimate (field and message browser) | https://fiximate.fixtrading.org/ |

## Engines and libraries studied

| Project | Relevance | Where |
|---|---|---|
| QuickFIX (C++), QuickFIX/J, QuickFIX/n, QuickFIX/Go | Feature-parity reference; settings vocabulary; acceptance suite | https://github.com/quickfix/quickfix · https://github.com/quickfix-j/quickfixj · https://github.com/connamara/quickfixn · https://github.com/quickfixgo/quickfix |
| Artio | Engine/library split over Aeron; zero-allocation Java; FIXP/iLink3 | https://github.com/real-logic/artio |
| Fix8 | Schema-compiled C++ codecs; published encode/decode figures | https://github.com/fix8/fix8 · http://fix8.org/performance.html |
| hffix | Header-only zero-copy C++ parser design | https://github.com/jamesdbrock/hffix |
| llfix and fix-engine-benchmarks | Reproducible cross-engine latency methodology | https://github.com/CorewareLtd/fix-engine-benchmarks |
| NexusFix | C++23 SIMD/zero-copy parsing results | https://github.com/StratCraftsAI/NexusFix |
| SwiftFIX | AVX2 stream splitting; per-message hardware counters | https://github.com/jtl06/SwiftFIX |
| Philadelphia | JVM engine: lazy parsing, send templates | https://github.com/paritytrading/philadelphia |
| FerrumFIX / HotFIX | Rust FIX layering (OSI-style separation) | https://github.com/ferrumfix/ferrumfix · https://docs.rs/hotfix |
| Simple Binary Encoding (Real Logic) | Reference SBE implementation and codegen approach | https://github.com/real-logic/simple-binary-encoding |
| Aeron / Agrona | Lock-free rings, back-pressure, design principles | https://github.com/real-logic/aeron |
| OnixS FIX Engine performance comparisons | Commercial reference numbers vs QuickFIX | https://help.onixs.biz/kb/onixs-fix-engine-c-vs-quickfix-c-performance-comparison |

## Java platform and zero-GC references

| Reference | Used for |
|---|---|
| JEP 454: Foreign Function & Memory API (final in JDK 22) — https://openjdk.org/jeps/454 | Off-heap `MemorySegment`, mapped journals, future native pollers |
| JEP 471 / JEP 498: deprecation of, and warnings on, `sun.misc.Unsafe` memory access — https://openjdk.org/jeps/471 · https://openjdk.org/jeps/498 | Why the core uses VarHandles / FFM and no Unsafe (ADR-0009) |
| JEP 508 / JEP 529: Vector API (tenth and eleventh incubator) — https://openjdk.org/jeps/508 · https://openjdk.org/jeps/529 | Optional SIMD scanner module |
| JEP 318: Epsilon, a no-op garbage collector — https://openjdk.org/jeps/318 | Zero-allocation proof in tests |
| `java.nio.channels.Selector#select(Consumer)` (JDK 11+) and Agrona issue #281 — https://github.com/real-logic/agrona/issues/281 | Garbage-free selector loop |
| Agrona (Real Logic / Aeron) — https://github.com/aeron-io/agrona | Reference algorithms for rings, primitive collections and buffers |
| Artio — https://github.com/real-logic/artio | Zero-GC Java FIX engine; comparison target |
| QuickFIX/J — https://github.com/quickfix-j/quickfixj | Settings vocabulary, `Application` contract, migration target, interop peer |
| Philadelphia — https://github.com/paritytrading/philadelphia | Lean zero-allocation Java FIX engine; comparison target |
| JMH, jcstress (OpenJDK Code Tools) — https://github.com/openjdk/jmh · https://github.com/openjdk/jcstress | Benchmarks and concurrency testing |
| Jazzer — https://github.com/CodeIntelligenceTesting/jazzer | Coverage-guided fuzzing for Java |
| async-profiler — https://github.com/async-profiler/async-profiler | CPU and allocation profiling |

## Papers, talks and articles

| Reference | Used for |
|---|---|
| M. Thompson et al., *Disruptor: High performance alternative to bounded queues for exchanging data between concurrent threads* (LMAX, 2011) | Ring design, single-writer principle, cache-line padding |
| G. Langdale, D. Lemire, *Parsing Gigabytes of JSON per Second* (VLDB Journal, 2019), arXiv:1902.08318 | SIMD structural-character scanning applied to SOH/`=` |
| D. Lemire et al., SWAR and fast integer parsing techniques (lemire.me blog) | Branch-free tag and integer parsing |
| G. Tene, *How NOT to Measure Latency* (talk) and HdrHistogram | Coordinated omission; percentile reporting |
| J. Axboe, *Efficient IO with io_uring* (2019) | Post-1.0 native poller via FFM |
| M. Thompson, *Mechanical Sympathy* (blog) and the LMAX architecture (M. Fowler, 2011) | Single-writer, zero-GC Java trading design |
| Aeron Design Principles (wiki) | Lock-free, non-blocking, single-writer, back-pressure, garbage-free in steady state |
| Seastar shared-nothing design (ScyllaDB) | Shard-per-core architecture |
| A-Team Insight, high-performance FIX messaging consortium benchmarks | Historical commercial vs open-source latency gap |
| TuringFix research note 01: *Open-source FIX engine landscape* (project docs) | Survey of engines, metrics and standards that motivated this design |
