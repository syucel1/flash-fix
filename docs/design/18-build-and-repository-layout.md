# Build, Packaging and Repository Layout

> **Status:** draft v1 (design commit 3)\
> **Satisfies:** NFR-POR-01..03, NFR-MNT-01..03, NFR-SEC-03

## Toolchain

| Item | Baseline | Notes |
|---|---|---|
| Language | C++20 | [ADR-0001](adr/0001-language-cpp20.md). C++23 features used behind feature macros only |
| Compilers | GCC ≥ 12, Clang ≥ 16, MSVC 19.38+ | GCC and Clang are the performance references |
| Build system | CMake ≥ 3.25, Ninja | Presets in `CMakePresets.json` |
| Package management | CMake `FetchContent` with pinned commits and hashes; optional vcpkg manifest | No network access needed at build time when `TFX_DEPS_DIR` points at a mirror |
| Code generation | `tfxgen`, built first and run as a custom command | Output under the build tree, never committed |
| Formatting and lint | clang-format 18, clang-tidy 18 | CI fails on diff or warnings |
| Coverage | llvm-cov (Clang) / gcovr (GCC) | See [Testing and Compliance](16-testing-and-compliance.md) |

### CMake presets

| Preset | Purpose |
|---|---|
| `dev` | Debug, assertions, allocation tracking, all tests |
| `release` | `-O3 -march=x86-64-v3`, LTO, assertions off |
| `native` | `release` plus `-march=native` for local benchmarking |
| `asan`, `ubsan`, `tsan` | Sanitizer builds for CI |
| `coverage` | Clang source-based coverage |
| `fuzz` | libFuzzer targets (Clang) |
| `windows-msvc` | MSVC x64 functional build |

## Repository layout

```
turing-fix/
├── CMakeLists.txt
├── CMakePresets.json
├── cmake/                     # toolchain helpers, warnings, sanitizers, codegen functions
├── include/turingfix/         # PUBLIC headers only
│   ├── core/                  # expected.hpp, decimal.hpp, span helpers, clock.hpp
│   ├── dict/                  # ir.hpp, dictionary.hpp
│   ├── tagvalue/              # message_view.hpp, message_writer.hpp, validator.hpp
│   ├── sbe/                   # sbe runtime, sofh.hpp
│   ├── session/               # session_id.hpp, settings.hpp
│   ├── store/                 # message_store.hpp
│   ├── engine/                # application.hpp, engine.hpp, initiator.hpp, acceptor.hpp
│   ├── obs/                   # metrics.hpp, log.hpp
│   └── compat/quickfix.hpp    # migration shim
├── src/                       # private implementation, mirrors include/
│   ├── core/  dict/  tagvalue/  sbe/  session/  fixp/  store/  net/  obs/  engine/
├── spec/                      # machine-readable inputs
│   ├── quickfix/              # FIX40.xml … FIX50SP2.xml, FIXT11.xml (BSD-licensed)
│   ├── orchestra/             # FIX Latest Orchestra repository
│   ├── sbe/                   # generated + venue SBE schemas
│   └── dialects/              # example custom dialect overlays
├── tools/
│   ├── tfxgen/                # code generator
│   ├── tfxlog/                # journal / log decoder
│   ├── tfxbench/              # benchmark driver
│   ├── tfxsim/                # initiator / acceptor simulator
│   ├── tfxadmin/              # admin CLI
│   └── docs/                  # documentation build
├── tests/
│   ├── unit/                  # GoogleTest, per module
│   ├── property/              # randomised / round-trip tests
│   ├── fuzz/                  # libFuzzer targets + seed corpora
│   ├── acceptance/            # QuickFIX .def scenarios + runner
│   ├── conformance/           # ISO 3531-3 and FIXP scenario suites
│   ├── interop/               # against QuickFIX/J and QuickFIX C++ peers
│   └── integration/           # multi-session, crash recovery, soak
├── bench/                     # Google Benchmark micro + e2e harness
├── examples/                  # tradeclient, executor, ordermatch ports, dual-stack demo
├── docs/
│   ├── design/  site/  pdf/   # this documentation
└── .github/workflows/         # CI pipelines
```

Rules:
- `include/` contains only what users may include. Every public header compiles on its own (CI generates one translation unit per header).
- Tests mirror the source tree; each test file names the requirement IDs it verifies.

## Third-party dependencies

The full rationale is in [ADR-0006](adr/0006-dependencies.md).

| Dependency | Used by | Required? | Licence |
|---|---|---|---|
| pugixml | `tfx_dict` loaders (start-up only) | Yes | MIT |
| OpenSSL 3 | TLS (FIXS) | Optional (`TFX_WITH_TLS`) | Apache-2.0 |
| GoogleTest | tests | Tests only | BSD-3 |
| Google Benchmark | micro benchmarks | Bench only | Apache-2.0 |
| HdrHistogram_c | latency histograms | Yes (small, vendored) | BSD-2 / CC0 |
| fmt | tools and non-hot-path formatting | Tools only | MIT |
| CLI11 | tool command lines | Tools only | BSD-3 |
| Solarflare TCPDirect / ef_vi | kernel-bypass backend | Optional (`TFX_WITH_TCPDIRECT`) | vendor |
| liburing | io_uring backend | Optional (`TFX_WITH_IOURING`) | MIT / LGPL |

The runtime libraries (`tfx_core`, codecs, session, store, engine) depend only on the standard library, pugixml (start-up only) and HdrHistogram.

## Build options

| Option | Default | Effect |
|---|---|---|
| `TFX_WITH_TLS` | ON | Build FIXS/TLS support |
| `TFX_WITH_TCPDIRECT` | OFF | Build the TCPDirect transport |
| `TFX_WITH_IOURING` | OFF | Build the io_uring transport |
| `TFX_SIMD` | `auto` | `auto`, `avx512`, `avx2`, `neon`, `scalar` (runtime dispatch is always compiled in for `auto`) |
| `TFX_FIX_VERSIONS` | `all` | Restrict generated dictionaries (e.g. `FIX44;FIX50SP2`) to cut build time |
| `TFX_ALLOC_TRACKING` | ON in dev | Count allocations per thread for no-alloc assertions |
| `TFX_BUILD_TESTS`, `TFX_BUILD_BENCH`, `TFX_BUILD_TOOLS`, `TFX_BUILD_EXAMPLES` | ON | Optional component builds |

## Packaging

- **CMake package**: `find_package(TuringFix CONFIG)` with imported targets `TuringFix::engine` and so on, plus a `tfx_generate()` CMake function for user dialects.
- **Source and binary archives** per release for Linux (x86-64, aarch64) and Windows (x64).
- **vcpkg port** and **Conan recipe** after 1.0.
- **Versioning**: SemVer. The public API is `include/turingfix/**`. Wire formats, the journal format and settings keys are versioned separately and documented.
- Every release publishes an **SBOM** (SPDX) and a benchmark report.

## Coding standards

- C++ Core Guidelines as the baseline, with these hot-path rules (checked by review and `clang-tidy` where possible):
  - no `new`/`delete`, `std::string`, `std::map`, `std::function` or `shared_ptr` on hot paths
  - no virtual calls inside per-field loops; static polymorphism (templates, concepts) instead
  - `[[likely]]`/`[[unlikely]]` only with a benchmark showing the benefit
  - `noexcept` on every hot-path function
- Naming: `snake_case` for functions and variables, `PascalCase` for types, `kConstant` for constants, `TFX_` prefix for macros.
- Headers use `#pragma once`. No `using namespace` in headers.
- Every public type and function carries a Doxygen comment, and the API reference is generated in CI.
