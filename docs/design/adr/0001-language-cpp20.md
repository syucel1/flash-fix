# ADR-0001: Implement TuringFix in C++20

- **Status:** Superseded by [ADR-0007](0007-language-java-zero-gc.md)
- **Date:** 2026-12-01
- **Drivers:** NFR-LAT-01..02, NFR-DET-01..02, NFR-POR-01..03, G1, G7

## Context

TuringFix must reach sub-microsecond, allocation-free hot paths and still be a complete, QuickFIX-class product that trading firms can adopt. The language choice fixes the latency ceiling, the contributor pool, the integration story with existing trading stacks, and how quickly a ~40K-line codebase can be built.

## Options considered

1. **C++20.**
   - *Pros:* industry standard for low-latency trading; full control over memory layout, SIMD and kernel-bypass APIs (TCPDirect, ef_vi and DPDK are C APIs); QuickFIX users are mostly C++; mature tooling (sanitizers, libFuzzer, perf).
   - *Cons:* memory-safety risk, mitigated by sanitizers, fuzzing, bounds-checked views and a strict style guide.
2. **Rust.**
   - *Pros:* memory safety with C-like speed; good SIMD and async ecosystem.
   - *Cons:* smaller pool of trading developers; most venue and kernel-bypass SDKs are C/C++; the FFI boundary for the large installed base of C++ trading apps adds friction; existing Rust FIX crates are early-stage, so there is little to build on.
3. **Java (GC-free, Artio/Chronicle style).**
   - *Pros:* productive; proven by Artio and Chronicle.
   - *Cons:* that niche is already well served (Artio, QuickFIX/J, Chronicle); JIT warm-up and safepoints complicate tail latency; does not differentiate.
4. **C++23 baseline.**
   - *Pros:* `std::expected`, `std::mdspan`, deducing `this`.
   - *Cons:* MSVC and older GCC support is still uneven for some firms' toolchains in 2026.

## Decision

Use **C++20** as the language baseline, with CMake. C++23 features (`std::expected`, `std::print`) may be used behind feature-test macros with in-house fallbacks. Rust remains an option for tools or future bindings.

## Consequences

- Safety comes from discipline and tooling: ASan, UBSan and TSan in CI, continuous fuzzing of every decoder, span-based bounds-checked APIs, and no raw owning pointers.
- A C ABI (`tfx_c.h`) is planned post-1.0 to enable Python, Java, .NET and Rust bindings.
- The baseline is revisited (new ADR) when C++23 is uniformly available on the supported compilers.
