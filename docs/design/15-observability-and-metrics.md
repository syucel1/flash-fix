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

- The shard writes a record `{type, session, ts, len, bytes}` to its log ring with a single bulk copy into off-heap memory. If the ring is full, the record is **dropped and counted** (`ffx_log_dropped_total`). Logging never blocks trading. `FFX.LogPolicy=block` exists for compliance environments that prefer stalling to loss.
- The service thread writes binary log segments (same record framing as the journal) and, if `FileLogPath` is set, QuickFIX-compatible text files: `<SessionID>.messages.current.log` and `<SessionID>.event.current.log`. Existing log-scraping tools keep working.
- Event messages are **format strings plus arguments** recorded as IDs and raw values, formatted later on the service thread (the NanoLog / Chronicle-style "deferred formatting" approach). Recording costs about 20–40 ns and allocates nothing; no SLF4J or `String` work happens on the shard.
- Password fields are masked at formatting time ([Security](12-security.md#secrets-handling-nfr-sec-02)).
- Screen logging (`ScreenLogShowIncoming`, …) is supported for development and runs through the same pipeline.

## Metrics

Per-session counters and gauges live in an **off-heap counters region** (one padded 64-byte slot per counter), owned by the shard and **written with `VarHandle.setOpaque` / plain-ordered stores**. The service thread reads them periodically with `getOpaque`; no locks are used. Because the region can be a memory-mapped file (`FFX.CountersFile`), an external process (`ffxadmin stat`) can read live counters without touching the JVM, in the style of Aeron's `AeronStat`.

| Metric | Type | Labels |
|---|---|---|
| `ffx_messages_total` | counter | session, direction, msg_type (bounded cardinality: top 32 types + "other") |
| `ffx_bytes_total` | counter | session, direction |
| `ffx_session_state` | gauge | session |
| `ffx_seq_next_sender`, `ffx_seq_next_target` | gauge | session |
| `ffx_gaps_total`, `ffx_resend_requests_total`, `ffx_messages_resent_total`, `ffx_gap_fills_total` | counter | session, direction |
| `ffx_rejects_total` | counter | session, direction, reason |
| `ffx_heartbeat_timeouts_total`, `ffx_disconnects_total` | counter | session, reason |
| `ffx_garbled_total` | counter | session |
| `ffx_send_ring_bytes`, `ffx_hold_queue_depth` | gauge | session |
| `ffx_backpressure_total`, `ffx_slow_consumer` | counter / gauge | session |
| `ffx_shard_loop_iterations_total`, `ffx_shard_busy_ratio` | counter / gauge | shard |
| `ffx_callback_duration_max_ns` | gauge | shard (watchdog for blocking apps) |
| `ffx_log_dropped_total`, `ffx_journal_sync_lag_ms` | counter / gauge | shard |
| `ffx_clock_drift_ns` | gauge | process |
| `ffx_gc_count`, `ffx_gc_pause_ms_total` | counter | process, collector (should stay flat after warm-up) |
| `ffx_allocated_bytes` | gauge | shard thread (`ThreadMXBean`, sampled by the service thread; must stay flat) |
| `ffx_safepoint_time_ms_total` | counter | process (from JFR `SafepointBegin`/`End`) |

Export: Prometheus text format on `FFX.Metrics.Listen` (FR-OBS-05), plus a JSON snapshot through the admin interface.

## Latency histograms

FlashFix measures itself (FR-OBS-03) with pre-allocated histograms: an in-house log-linear histogram by default, or HdrHistogram through the optional `flashfix-obs-hdr` module (3 significant digits, 1 ns – 10 s range). Recording never allocates:

| Histogram | Start | End |
|---|---|---|
| `decode` | Framer emits the message | Validated view ready |
| `inbound` | Bytes read from the socket | `from_app` invoked |
| `app` | `from_app` invoked | `from_app` returned |
| `encode` | `send()` called | Message bytes complete |
| `outbound` | `send()` called | `channel.write()` returned |
| `tick_to_trade` (opt.) | Inbound read | First outbound send caused within the callback |

- Timestamps come from `System.nanoTime()`, and each sample is one call (~20 ns). Sampling is configurable (`FFX.LatencySampling=1/1|1/16|off`) to bound overhead.
- Each shard records into its own histogram. The service thread swaps and merges histograms on an interval (double buffering, no locks), so they never contend.
- Histograms are exposed as Prometheus summaries (p50, p90, p99, p99.9, p99.99, max), dumped on shutdown, and readable with `ffxadmin latency`.

## JFR and GC evidence

- FlashFix defines **custom JFR events** (`io.flashfix.SessionLogon`, `SessionLogout`, `SequenceGap`, `ResendCompleted`, `SlowConsumer`, `Backpressure`), committed from the service thread from shard event records. They are never emitted per message, so continuous JFR recording in production is cheap.
- The service thread subscribes to JDK events (`jdk.GarbageCollection`, `jdk.SafepointBegin`, `jdk.ObjectAllocationSample`) through a JFR `RecordingStream`. Any GC or allocation sample attributed to a shard thread after warm-up raises a **zero-GC violation** event, increments `ffx_zero_gc_violations_total` and is logged with the allocation stack trace. That is the production counterpart of the CI allocation tests.

## Admin interface

Two front ends, both served by the service thread: **JMX MBeans** (one per session plus one for the engine, compatible in spirit with `quickfixj-jmx`), and a small request/response protocol on `FFX.Admin.Listen` (localhost TCP or a Unix-domain socket via `UnixDomainSocketAddress`; JSON lines). Commands that change session state are forwarded to the owning shard through its control ring and executed there, so session state remains single-writer.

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

`ffxadmin` is the CLI client. The same API is available in-process via `Engine.admin()`, and through JMX for tools such as JConsole or JDK Mission Control.

## Tooling

| Tool | Purpose |
|---|---|
| `ffxlog` | Decode binary logs and journals to text, JSON or a pretty view; filter by session, MsgType, time or tag value; follow mode (`-f`) |
| `ffxadmin` | Admin CLI; also `config check` for offline validation |
| `ffxsim` | Scriptable initiator/acceptor simulator for testing counterparties and load |
| `ffxbench` | Benchmark driver ([Performance Engineering](17-performance-engineering.md)) |
| `ffxgen` | Code generator ([Dictionaries and Code Generation](06-dictionary-and-codegen.md)) |
