# Testing and Compliance

> **Status:** draft v2 (Java rework, design commit 15)\
> **Satisfies:** G5, G6, NFR-TST-01..03, NFR-REL-01..03, traceability rules in [Requirements](02-requirements.md#traceability)

"Fully compliant" and "extensively tested" are claims. This page makes them checkable: every layer has a defined test strategy, a coverage gate and a CI job.

## Test pyramid

```mermaid
flowchart TB
    S["Soak / chaos (72 h, nightly-weekly)"]
    I["Interop: QuickFIX/J peers (in-process), Artio"]
    C["Conformance: ISO 3531-3 + QuickFIX acceptance (.def) + FIXP scenarios"]
    G["Integration: engine + sockets + journal + crash recovery"]
    P["Property + fuzz: codecs, framers, FSMs, parsers"]
    Z["Zero-GC proof: AllocationGuard + Epsilon GC + JFR"]
    U["Unit: every module (JUnit 5)"]
    S --- I --- C --- G --- Z --- P --- U
```

| Layer | Framework | Runs | Approx. share of test code |
|---|---|---|---|
| Unit | JUnit 5 + AssertJ | Every commit | 42% |
| Property | jqwik (seeded, shrinking, reproducible) | Every commit (short), nightly (long) | 15% |
| Fuzz | Jazzer (coverage-guided, libFuzzer-based), seed corpora in repo | Every commit (60 s per target), nightly (hours) | 5% |
| Zero-GC | `AllocationGuard`, Epsilon-GC runs, JFR allocation checks | Every commit | 3% |
| Concurrency | jcstress for rings, hand-offs, counters | Every commit (quick mode), nightly (full) | 2% |
| Conformance | Scenario runner over sans-I/O state machines | Every commit | 15% |
| Integration | Real sockets on loopback, temp directories, fault injection | Every commit | 12% |
| Interop | QuickFIX/J peers in the same test JVM; Artio peer | Every commit (core set), nightly (full) | 3% |
| Soak / chaos | `tfxsim` swarms with random faults | Nightly (1 h), weekly (72 h) | 5% |

## Unit tests

- One test class per production class, in the same package under `src/test/java`. Tests are tagged with requirement IDs: `@Requirement("FR-COD-03")` registers the test in the traceability report.
- **Allocation assertions:** hot-path tests wrap the code under test in `AllocationGuard.assertNoAllocation(() -> …)`, which fails if the thread's allocated-bytes counter (`ThreadMXBean.getThreadAllocatedBytes`) moves after warm-up iterations (NFR-DET-01).
- **Clock control:** all time-dependent code takes time as input. Tests use `ManualClock`; there are no sleeps in unit tests.
- **Golden files** for generated code, the pretty printer, IR snapshots and log formats live in `tests/golden/`, with an `--update-golden` flag.

## Property and fuzz tests

### Properties (examples)

| Property | Generator |
|---|---|
| `decode(encode(m)) == m` for every generated message type | Random message trees from the dictionary (respecting presence, groups and types) |
| SWAR and Vector API tokenizer output == simple reference tokenizer output | Random valid and invalid byte strings |
| Generated-code validation == runtime-dictionary validation | Random messages with injected violations |
| Framer is fragmentation-invariant (any split of a stream yields the same messages) | Random streams × random split points |
| `Decimal` parse/format round-trip; ordering consistent with exact rationals | Random mantissa and exponent |
| Journal recovery returns exactly the appended prefix after truncation at any byte | Random append sequences × random crash point |
| SBE encode → tagvalue rendering → SBE encode is stable | Random SBE messages |

### Fuzz targets

`FramerFuzz`, `TokenizerFuzz`, `StructurerValidatorFuzz` (with FIX 4.4 and 5.0 SP2 dictionaries), `SofhFuzz`, `SbeDecoderFuzz` (generated), `FixSessionFuzz` (event sequences into the FSM), `FixpSessionFuzz`, `SettingsParserFuzz`, `DictionaryLoaderFuzz`, `JournalRecoveryFuzz`. All are Jazzer `@FuzzTest` methods that also run as plain regression tests over the corpus.

- Seed corpora include real-world messages from every bundled dictionary's example set, plus all conformance scenario messages.
- Uncaught exceptions (including `IndexOutOfBoundsException` from bounds-checked `Bytes`), infinite loops and timeouts fail CI. Minimised reproducers are added to `tests/regression/`.
- Corpora are kept in a separate artefact store and grow nightly. Coverage-guided fuzzing campaigns run before every release.

## Conformance

### ISO 3531-3 session test cases

The FIX session layer test cases (published by the FIX Trading Community and standardised as ISO 3531-3:2022) define mandatory and optional scenarios: logon variants, sequence handling, resends, gap fill, heartbeats, test requests, rejects and logout. Each is encoded as a **scenario script** run directly against the sans-I/O `FixSession`:

```yaml
# tests/conformance/iso3531-3/2b_msgseqnum_higher_than_expected.yaml
id: "2.b"
title: "Receive message with MsgSeqNum higher than expected"
profile: [FIX.4.2, FIX.4.4, FIXT.1.1]
setup: { role: acceptor, logged_on: true, next_target_seq: 5 }
steps:
  - receive: { 35: "D", 34: 7 }
  - expect_send: { 35: "2", 7: 5, 16: 0 }   # 16=999999 under FIX.4.0/4.1 profiles
  - expect_state: Resending
  - receive: { 35: "4", 34: 5, 123: "Y", 36: 7, 43: "Y" }
  - expect_deliver: { 35: "D", 34: 7 }       # held message released after gap fill
  - expect_state: Active
requirements: [FR-SES-04]
```

- Every mandatory case is implemented. Optional cases are implemented when the feature exists, and are otherwise listed as "not applicable" with the reason.
- The same scripts run in **live mode** too: the runner drives a real `Engine` over loopback sockets through `tfxsim`, verifying that the transport and journal integration preserve the behaviour.
- A generated **conformance report** (HTML, published with each release) lists every case, its result and the TuringFix version.

### QuickFIX acceptance suite

QuickFIX ships a large set of `.def` acceptance scenarios (shared by its C++, Java, .NET and Go implementations) that exercise session behaviour per FIX version. TuringFix includes a **`.def` runner** that replays them against TuringFix as the server-under-test, with the same pass/fail semantics. This is the most direct evidence of QuickFIX parity (G1). Scenarios that encode QuickFIX-specific (non-normative) behaviour are tagged and documented where TuringFix intentionally differs.

### FIXP and SBE scenarios

- FIXP: negotiation and establishment (success and each reject code), implicit sequencing, retransmission (recoverable), NotApplied (idempotent), keep-alive timeout, re-establish on a new connection with the same UUID, terminate and finish.
- SBE: the reference schemas and examples from the FIX SBE repository decode and encode byte-identically. Schema-extension tests check that older decoders read newer messages and vice versa.

### Model checking the session state machine

Because the session FSM is pure, a bounded **exhaustive explorer** (`tests/model/`) enumerates all event sequences up to depth N (N≈8, with a small alphabet: in-order message, gap, duplicate, PossDup, ResendRequest, GapFill, Reset, timer, disconnect) and checks invariants after every step:

- No sequence number is delivered to the application twice without PossDup.
- `next_target_seq` never decreases, except via SequenceReset-Reset or a reset logon.
- Every ResendRequest range is eventually satisfied or the session disconnects.
- The outbound sequence is strictly increasing on the wire; resends carry PossDupFlag=Y.

## Zero-GC verification

Zero GC is a release-blocking requirement (NFR-DET-01, NFR-DET-04), so it is proven three independent ways:

| Layer | Method | Catches |
|---|---|---|
| Unit | `AllocationGuard` around every hot-path scenario (decode, encode, session events, journal append, logging, timers), after warm-up iterations | Any allocation on the calling thread |
| Integration | Full engine runs (initiator ↔ acceptor, all protocol combinations, resends, reconnects) under `-XX:+UseEpsilonGC -Xmx256m`, with traffic volumes far larger than the heap | Steady-state allocation anywhere, including JDK internals |
| Benchmark and soak | GC MXBean counts and JFR `ObjectAllocationSample` events filtered to shard threads | Rare-path allocation that tests did not reach |

Each allocation found is a bug. The failing test reports the allocation site (JFR stack trace), and the fix lands with a regression test.

## Integration tests

- Multi-session engines (initiator ↔ acceptor over loopback) with every protocol combination.
- **Crash recovery:** a child JVM is killed with `SIGKILL` (`Process.destroyForcibly()`) at random points mid-stream; on restart, sequence numbers and resends are verified (NFR-REL-01).
- **Fault injection** at the transport layer (`FaultyTransport`): partial reads and writes, delays, resets, duplicated or reordered segments across reconnects.
- **Schedule tests** with an accelerated simulated wall clock across DST transitions and weekly windows.

## Interop tests

QuickFIX/J is a Java library, so interop peers run **in the same test JVM** over loopback sockets. No containers are needed, and every CI run includes the core interop set:

| Peer | Versions | Scenarios |
|---|---|---|
| QuickFIX/J (latest release) | FIX 4.2, 4.4, FIXT/5.0 SP2 | Logon, order flow, gaps both ways, resend with PossDup, reset, TLS |
| QuickFIX/J (previous major) | FIX 4.4 | Logon, order flow, resend |
| TuringFix ↔ TuringFix | FIXP-SBE | Full FIXP scenario set |
| Artio | FIX 4.4, FIXP generic | Cross-implementation sanity (nightly) |

## Coverage policy (NFR-TST-01)

| Module | Line | Branch | Notes |
|---|---|---|---|
| `core`, `tagvalue`, `sbe`, `store` | ≥ 90% | ≥ 80% | Enforced per module |
| `session`, `fixp` | ≥ 95% | ≥ 90% | Pure FSMs; conformance + model checking make this practical |
| `transport`, `engine`, `obs` | ≥ 80% | ≥ 70% | Platform branches excluded per OS |
| Generated code | — | — | Excluded; its generator is covered instead |

- Measured with JaCoCo, aggregated across modules. A coverage drop of more than 0.5% on a touched module fails the pull request.
- Nightly **mutation testing** (PIT) on `session` and `tagvalue` reports the surviving-mutant ratio as a quality signal (not a gate).

## CI

| Job | Trigger | Contents |
|---|---|---|
| `build-matrix` | PR, push | JDK 21, 25, latest GA × Linux x86-64; JDK 21 on Linux aarch64, Windows and macOS |
| `test` | PR, push | Unit + property (short) + conformance + integration |
| `zero-gc` | PR, push | Epsilon-GC integration runs + `AllocationGuard` suite on JDK 21 and 25 |
| `jcstress` | PR (quick), nightly (full) | Rings, hand-offs, counters |
| `fuzz-smoke` | PR, push | 60 s per fuzz target |
| `coverage` | PR, push | Coverage report + gates |
| `lint` | PR, push | Spotless, Error Prone, ArchUnit (dependency and `@HotPath` rules), javadoc lint |
| `bench-gate` | PR (label) / nightly | Micro-benchmarks on a dedicated runner; > 5% regression fails ([Performance Engineering](17-performance-engineering.md#regression-gates-nfr-tst-03)) |
| `interop` | PR (core), nightly (full) | QuickFIX/J and Artio peers |
| `fuzz-long`, `soak` | nightly / weekly | Long fuzzing campaigns, 1 h / 72 h soak |
| `release` | tag | All of the above + conformance report + benchmark report + SBOM |
