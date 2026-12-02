# Observability and Metrics

> **Status:** draft v2 (Java rework, design commit 14)\
> **Satisfies:** FR-OBS-01..05, FR-STO-05, G8, NFR-DET-02

Observability must not cost latency. Everything observable is produced on the shard as a **compact binary record** written to an SPSC ring, and formatted, aggregated and exported on the **service thread**.

```mermaid
flowchart LR
    subgraph Shard["Shard thread"]
      E["events, messages,<br/>counters, latency samples"] --> R["SPSC rings<br/>(binary records)"]
    end
    R --> SV["Service thread"]
    SV --> L1["Message log files<br/>(binary + text)"]
    SV --> L2["Event log"]
    SV --> M["Metrics registry"]
    M --> P["Prometheus endpoint"]
    M --> A["Admin interface"]
    SV --> H["Histogram snapshots"]
    SV --> JF["JFR events + JMX MBeans"]
```

## Logging

### What is logged

| Log | Content | Default |
|---|---|---|
| Message log (incoming) | Every inbound message: bytes, receive timestamp, session | On |
| Message log (outgoing) | Every outbound message, including resends | On (the journal already holds outbound bytes; the log references them to avoid a second copy) |
| Event log | Logon, logout, gaps, rejects, resends, schedule transitions, errors, config warnings | On |
| Debug trace | Per-step session decisions | Off (compile-time and runtime switch) |

### How

- The shard writes a record `{type, session, ts, len, bytes}` to its log ring with a single bulk copy into off-heap memory. If the ring is full, the record is **dropped and counted** (`tfx_log_dropped_total`). Logging never blocks trading. `TFX.LogPolicy=block` exists for compliance environments that prefer stalling to loss.
- The service thread writes binary log segments (same record framing as the journal) and, if `FileLogPath` is set, QuickFIX-compatible text files: `<SessionID>.messages.current.log` and `<SessionID>.event.current.log`. Existing log-scraping tools keep working.
- Event messages are **format strings plus arguments** recorded as IDs and raw values, formatted later on the service thread (the NanoLog / Chronicle-style "deferred formatting" approach). Recording costs about 20–40 ns and allocates nothing; no SLF4J or `String` work happens on the shard.
- Password fields are masked at formatting time ([Security](12-security.md#secrets-handling-nfr-sec-02)).
- Screen logging (`ScreenLogShowIncoming`, …) is supported for development and runs through the same pipeline.

## Metrics

Per-session counters and gauges live in an **off-heap counters region** (one padded 64-byte slot per counter), owned by the shard and **written with `VarHandle.setOpaque` / plain-ordered stores**. The service thread reads them periodically with `getOpaque`; no locks are used. Because the region can be a memory-mapped file (`TFX.CountersFile`), an external process (`tfxadmin stat`) can read live counters without touching the JVM, in the style of Aeron's `AeronStat`.

| Metric | Type | Labels |
|---|---|---|
| `tfx_messages_total` | counter | session, direction, msg_type (bounded cardinality: top 32 types + "other") |
| `tfx_bytes_total` | counter | session, direction |
| `tfx_session_state` | gauge | session |
| `tfx_seq_next_sender`, `tfx_seq_next_target` | gauge | session |
| `tfx_gaps_total`, `tfx_resend_requests_total`, `tfx_messages_resent_total`, `tfx_gap_fills_total` | counter | session, direction |
| `tfx_rejects_total` | counter | session, direction, reason |
| `tfx_heartbeat_timeouts_total`, `tfx_disconnects_total` | counter | session, reason |
| `tfx_garbled_total` | counter | session |
| `tfx_send_ring_bytes`, `tfx_hold_queue_depth` | gauge | session |
| `tfx_backpressure_total`, `tfx_slow_consumer` | counter / gauge | session |
| `tfx_shard_loop_iterations_total`, `tfx_shard_busy_ratio` | counter / gauge | shard |
| `tfx_callback_duration_max_ns` | gauge | shard (watchdog for blocking apps) |
| `tfx_log_dropped_total`, `tfx_journal_sync_lag_ms` | counter / gauge | shard |
| `tfx_clock_drift_ns` | gauge | process |
| `tfx_gc_count`, `tfx_gc_pause_ms_total` | counter | process, collector (should stay flat after warm-up) |
| `tfx_allocated_bytes` | gauge | shard thread (`ThreadMXBean`, sampled by the service thread; must stay flat) |
| `tfx_safepoint_time_ms_total` | counter | process (from JFR `SafepointBegin`/`End`) |

Export: Prometheus text format on `TFX.Metrics.Listen` (FR-OBS-05), plus a JSON snapshot through the admin interface.

## Latency histograms

TuringFix measures itself (FR-OBS-03) with pre-allocated histograms: an in-house log-linear histogram by default, or HdrHistogram through the optional `turingfix-obs-hdr` module (3 significant digits, 1 ns – 10 s range). Recording never allocates:

| Histogram | Start | End |
|---|---|---|
| `decode` | Framer emits the message | Validated view ready |
| `inbound` | Bytes read from the socket | `from_app` invoked |
| `app` | `from_app` invoked | `from_app` returned |
| `encode` | `send()` called | Message bytes complete |
| `outbound` | `send()` called | `send()` syscall returned (or bypass equivalent) |
| `tick_to_trade` (opt.) | Inbound read | First outbound send caused within the callback |

- Timestamps come from `System.nanoTime()`, and each sample is one call (~20 ns). Sampling is configurable (`TFX.LatencySampling=1/1|1/16|off`) to bound overhead.
- Each shard records into its own histogram. The service thread swaps and merges histograms on an interval (double buffering, no locks), so they never contend.
- Histograms are exposed as Prometheus summaries (p50, p90, p99, p99.9, p99.99, max), dumped on shutdown, and readable with `tfxadmin latency`.

## JFR and GC evidence

- TuringFix defines **custom JFR events** (`io.turingfix.SessionLogon`, `SessionLogout`, `SequenceGap`, `ResendCompleted`, `SlowConsumer`, `Backpressure`), committed from the service thread from shard event records. They are never emitted per message, so continuous JFR recording in production is cheap.
- The service thread subscribes to JDK events (`jdk.GarbageCollection`, `jdk.SafepointBegin`, `jdk.ObjectAllocationSample`) through a JFR `RecordingStream`. Any GC or allocation sample attributed to a shard thread after warm-up raises a **zero-GC violation** event, increments `tfx_zero_gc_violations_total` and is logged with the allocation stack trace. That is the production counterpart of the CI allocation tests.

## Admin interface

Two front ends, both served by the service thread: **JMX MBeans** (one per session plus one for the engine, compatible in spirit with `quickfixj-jmx`), and a small request/response protocol on `TFX.Admin.Listen` (localhost TCP or a Unix-domain socket via `UnixDomainSocketAddress`; JSON lines). Commands that change session state are forwarded to the owning shard through its control ring and executed there, so session state remains single-writer.

| Command | Effect |
|---|---|
| `sessions` | List sessions with state, role, shard, sequence numbers and last activity |
| `session <id>` | Detailed status, counters and latency summary |
| `logon <id>` / `logout <id> [text]` | Start or stop a session (overrides the schedule until the next window) |
| `reset <id>` | Send Logon with ResetSeqNumFlag on the next logon; reset the store now if disconnected |
| `set-seq <id> sender=N target=M` | Manual sequence management (FR-SES-12); journaled as `SEQ_RESET` |
| `send-test-request <id>` | Liveness probe |
| `log-level <component> <level>` | Adjust event log verbosity |
| `metrics` / `latency` | Snapshots |

`tfxadmin` is the CLI client. The same API is available in-process via `Engine.admin()`, and through JMX for tools such as JConsole or JDK Mission Control.

## Tooling

| Tool | Purpose |
|---|---|
| `tfxlog` | Decode binary logs and journals to text, JSON or a pretty view; filter by session, MsgType, time or tag value; follow mode (`-f`) |
| `tfxadmin` | Admin CLI; also `config check` for offline validation |
| `tfxsim` | Scriptable initiator/acceptor simulator for testing counterparties and load |
| `tfxbench` | Benchmark driver ([Performance Engineering](17-performance-engineering.md)) |
| `tfxgen` | Code generator ([Dictionaries and Code Generation](06-dictionary-and-codegen.md)) |
