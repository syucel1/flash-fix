# ADR-0004: Error handling without exceptions on the hot path

- **Status:** Superseded by [ADR-0008](0008-zero-gc-programming-model.md)
- **Date:** 2026-12-01
- **Drivers:** NFR-DET-02, NFR-LAT-03, NFR-REL-02

## Context

Exceptions in C++ cost nothing when not thrown, but on the throw path they allocate and unwind, taking microseconds. They also make control flow implicit. In a FIX engine, "errors" such as malformed messages or sequence gaps are normal protocol events that must be handled deterministically.

## Options considered

1. **Exceptions everywhere** (QuickFIX style: `FieldNotFound`, `IncorrectTagValue`, …).
2. **Error codes plus out-parameters.**
3. **`Expected<T, Error>` return values** with a compact `Error` type.

## Decision

- Hot-path APIs return `ffx::Expected<T, ffx::Error>`. `Error` is a trivially copyable 8-byte value: a 16-bit category, a 16-bit code and a 32-bit detail (usually the offending tag). Static context strings are looked up by code.
- Protocol violations are values passed to the session state machine, which applies the FIX-specified response (Reject with SessionRejectReason(373), BusinessMessageReject, Logout or disconnect).
- Exceptions are permitted in configuration loading, start-up, tools and the QuickFIX compat shim (which translates `Error` values into QuickFIX-style exceptions).
- Shard threads run with an exception barrier: an escaped exception is logged, the affected session is disconnected, and the shard continues. A configurable policy may abort the process instead.

## Consequences

- `[[nodiscard]]` on every `Expected`-returning function prevents ignored errors.
- `ffx::Expected` is replaced by `std::expected` via an alias when C++23 becomes the baseline.
- Users porting from QuickFIX get the exception-style API through the compat shim, and pay its cost only there.
