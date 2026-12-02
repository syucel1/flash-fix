# ADR-0002: Shard-per-core, run-to-completion threading

- **Status:** Accepted (language-neutral; still applies with Java, see [ADR-0007](0007-language-java-zero-gc.md))
- **Date:** 2026-12-01
- **Drivers:** NFR-LAT-02..03, NFR-DET-02, NFR-THR-01..02, FR-API-03

## Context

QuickFIX offers two models: a single reactor thread for all sessions, and a thread per session. Both share session objects across threads behind mutexes. Each hand-off between threads costs 100 ns – 1 µs and adds tail jitter (cache misses, scheduler wake-ups). Low-latency designs (LMAX, Aeron, Seastar, Chronicle) instead keep data on one thread and pass messages between threads only at the edges.

## Options considered

1. **Single global reactor** (QuickFIX `SocketInitiator`). Simple, but one slow session or callback delays every other session; no multi-core scaling.
2. **Thread per session** (QuickFIX `Threaded*`). Isolation, but needs locks for shared state, oversubscribes cores at high session counts, and its wake-up latency hurts tails.
3. **Separate I/O, codec and application threads** (pipeline). Good throughput, but adds at least two hand-offs per message.
4. **Shard per core, run to completion.** Each shard thread owns its sessions, sockets, timers and buffers, and runs I/O → codec → session → application → encode → write without hand-off. Scales by adding shards.

## Decision

Adopt **option 4**. Sessions are statically assigned to shards. Application callbacks run on the shard thread by default. Cross-thread interactions use bounded lock-free rings: application sends go through an MPSC ring, and observability events through SPSC rings to a service thread.

## Consequences

- Single-writer state: session and connection objects need no synchronisation.
- Application code that blocks in a callback stalls its shard. Mitigations: documentation, a watchdog metric for callback duration, and an opt-in `AppDispatch=queue` mode that hands messages to an application thread (one explicit hop, QuickFIX-threaded equivalent).
- Load balancing is static. Session-to-shard assignment is configuration; live migration is out of scope for 1.0.
- Acceptors need a hand-over step (listener on the service thread → owning shard) on connect.
