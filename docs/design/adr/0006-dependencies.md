# ADR-0006: Minimal, pinned third-party dependencies

- **Status:** Superseded by [ADR-0009](0009-off-heap-memory-and-dependencies.md)
- **Date:** 2026-12-01
- **Drivers:** NFR-SEC-03, NFR-POR-01, NFR-DET-01

## Context

Each dependency adds supply-chain risk, build complexity and possible hidden allocations or locks. Fix8, for example, needs Poco and TBB, and its users report that this is a burden. Trading firms often build in air-gapped environments.

## Decision

- **Runtime libraries depend only on:** the C++ standard library, pugixml (XML parsing at start-up only), HdrHistogram_c (vendored), and optionally OpenSSL 3 (TLS), liburing and TCPDirect.
- **Tests, benchmarks and tools may additionally use:** GoogleTest, Google Benchmark, fmt and CLI11.
- Dependencies are fetched with CMake `FetchContent`, pinned to exact commits with SHA-256 hashes, and can be redirected to a local mirror (`FFX_DEPS_DIR`) for offline builds.
- Adding a runtime dependency requires a new ADR.

## Consequences

- Some utilities are written in-house: rings, pools, decimal, timestamp formatting, and the settings-file parser. They are small, latency-critical and worth owning.
- Builds are reproducible and offline-capable, and an SBOM is straightforward to generate.
