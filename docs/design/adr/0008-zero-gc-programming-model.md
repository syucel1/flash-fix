# ADR-0008: Zero-GC programming model and error handling

- **Status:** Accepted (supersedes [ADR-0004](0004-error-handling.md))
- **Date:** 2026-12-02
- **Drivers:** NFR-DET-01..03, NFR-LAT-02..03, NFR-REL-02

## Context

Garbage collection pauses are the dominant source of latency outliers in Java trading systems. Even concurrent collectors (ZGC, Shenandoah) add barriers, background CPU use and occasional stalls. The reliable approach, used by Aeron, Artio and LMAX, is to **not allocate in steady state**, so the collector never has work to do.

## Decision

**Hot-path rules** (shard threads, after warm-up):

1. **No `new`** except at start-up, session creation and warm-up. All per-message objects are **flyweights** (reusable views over off-heap memory) or **pooled**.
2. **No boxing.** Primitive-specialised collections only (in-house `Int2ObjectHashMap`, `Long2LongHashMap`, `IntArrayList`, …). No `Integer`, `Long` or `Optional`.
3. **No capturing lambdas, iterators, streams, varargs or string concatenation** on hot paths. Callbacks are pre-allocated objects. Loops use indices.
4. **No `String` creation.** Text values are exposed as `CharSequence` views (`AsciiView`) over the buffer, or copied into caller-owned `MutableAsciiBuffer`s. `String` is available only through explicitly named allocating methods (`…AsString()`).
5. **No exceptions for control flow.** Hot-path methods return `int`/`long` status codes (negative = error code), or write into a reusable `ErrorInfo` flyweight. Exceptions are reserved for programming errors, start-up and tools.
6. **No hidden allocation from the JDK.** APIs known to allocate (`Selector.selectedKeys()` iteration, `LocalDateTime`, `String.format`, `ByteBuffer.slice()` per message, `SSLEngine` buffer growth) are banned on hot paths or wrapped in allocation-free alternatives.
7. **No reliance on escape analysis.** Code must be allocation-free as written, not only after C2 optimises it.
8. **Warm-up is explicit.** `Engine.warmUp()` drives every hot path (codec, session FSM, journal, logging) with synthetic traffic before sessions go live, so C2 compiles them and pools reach steady size.

**Error handling:**

- Protocol errors (bad checksum, missing required field, sequence too low) are **values** passed to the session state machine, which applies the FIX-specified response (Reject with SessionRejectReason(373), BusinessMessageReject, Logout or disconnect).
- Status codes are `int` constants in `io.turingfix.core.Status` (16-bit category, 16-bit code), plus an optional offending tag stored in a per-thread `ErrorInfo`.
- The QuickFIX/J compatibility layer translates status codes into QuickFIX/J's checked exceptions (`FieldNotFound`, `IncorrectTagValue`, `RejectLogon`, `DoNotSend`, …). Only that layer pays the cost.

**Verification (mandatory, in CI):**

- `AllocationGuard`: measures `ThreadMXBean.getThreadAllocatedBytes()` around hot-path test scenarios and fails if any bytes were allocated.
- **Epsilon GC runs:** integration and soak tests run with `-XX:+UseEpsilonGC` and a deliberately small heap. Any steady-state allocation eventually exhausts the heap and fails the job.
- Benchmarks record GC counts (`GarbageCollectorMXBean`) and JFR allocation events. A tracked benchmark that shows any GC event in steady state fails.

## Consequences

- APIs look different from QuickFIX/J's object-per-field model. The compat shim bridges the gap for migration, at an allocation cost.
- More in-house utility code: collections, ASCII views, decimal, timestamp formatting.
- Contributors need a short style guide and static checks: an ArchUnit/Error Prone rule set flags `new`, boxing, lambdas and `String` concatenation in `@HotPath` classes.
