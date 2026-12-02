# TuringFix observability stack

Everything needed to watch a TuringFix engine locally: Prometheus and Grafana for metrics,
Filebeat, Elasticsearch and Kibana for the FIX message log.

```
engine ──/metrics──────────────▶ Prometheus ──▶ Grafana (metrics + log panel)
   │                                                ▲
   └─ logs/*.ndjson (ECS) ──▶ Filebeat ──▶ Elasticsearch ──▶ Kibana
   └─ recordings/*.tfxr (binary flight recorder) ──▶ RecordingTool / --ndjson export
```

## Quick start

```bash
cd observability
docker compose up -d                                    # ~1 min until Kibana is ready
cd .. && ./gradlew :turingfix-observability:runDemo     # 500 orders/s of demo traffic
```

| | URL | |
|---|---|---|
| Grafana | http://localhost:3000 | admin / admin, opens on *TuringFix - engine overview* |
| Kibana | http://localhost:5601 | Dashboards → *TuringFix - FIX log* |
| Prometheus | http://localhost:9090 | Alerts tab shows the rules from `prometheus/alerts.yml` |
| Engine metrics | http://localhost:9464/metrics | the raw Prometheus text |

The demo writes into `observability/logs` and `observability/recordings`; pass settings with
`-PdemoArgs="Rate=2000 Seconds=60"`.

## Engine settings

Observability is configured with the usual session-settings keys:

```ini
[DEFAULT]
ServiceName=turingfix
NodeName=ldn-engine-1
MetricsPort=9464
MessageLogFile=/var/log/turingfix/turingfix-messages.ndjson
MessageLogMaxBytes=256m
MessageLogMaxFiles=10
RecordingDirectory=/var/lib/turingfix/recordings
RecordingSegmentSize=64m
RecordingMaxSegments=32
```

## What's where

| Path | |
|---|---|
| `docker-compose.yml` | Elasticsearch, Kibana, Filebeat, Prometheus, Grafana and a one-shot `setup` |
| `elasticsearch/index-template.json` | mappings for `turingfix-*`: ECS fields plus `fix.*`; `fix.fields` is `flattened` |
| `elasticsearch/ingest-pipeline.json` | adds `event.ingested` and `fix.route`, tidies Filebeat fields |
| `elasticsearch/ilm-policy.json` | merge after 2 days, delete after 30 |
| `filebeat/filebeat.yml` | `filestream` + `ndjson` parser, one index per dataset per day |
| `logstash/pipeline/turingfix.conf` | optional Filebeat → Logstash → Elasticsearch route |
| `kibana/turingfix-saved-objects.ndjson` | data view, saved searches (messages, rejects, events, failures, order flow), dashboard |
| `prometheus/prometheus.yml`, `alerts.yml` | scrape config and alert rules |
| `grafana/` | provisioned datasources and the *engine overview* and *latency* dashboards |

## Metrics

All names are prefixed `turingfix_` and carry a `node` label.

| Metric | Type | Labels |
|---|---|---|
| `fix_messages_total`, `fix_bytes_total` | counter | session, direction |
| `fix_rejects_total` | counter | session, reason (SessionRejectReason) |
| `fix_garbled_total`, `fix_oversize_total`, `fix_tokenize_errors_total` | counter | session |
| `fix_decode_latency_seconds` | histogram | session, msg_type |
| `session_next_seq_num` | gauge | session, direction |
| `session_logged_on` | gauge | session |
| `recorder_events_total`, `recorder_dropped_total` | counter | recorder |
| `recording_bytes_written_total`, `recording_events_written_total`, `recording_segments_total` | counter | |
| `log_lines_total`, `log_dropped_total` | counter | |
| `ring_used_bytes`, `ring_capacity_bytes` | gauge | ring |
| `jvm_gc_collections_total` | counter | gc |
| `jvm_memory_used_bytes`, `jvm_memory_max_bytes` | gauge | area |
| `jvm_buffer_pool_used_bytes`, `jvm_threads_live`, `process_uptime_seconds` | gauge | |

`jvm_gc_collections_total` is the one to watch: after warm-up it should not move.

## Log documents

One ECS 8.11 document per line. `event.dataset` is `turingfix.messages` for FIX messages and
`turingfix.events` for session events (state changes, rejects, gaps, errors). Useful KQL:

```
event.action:"reject" and fix.reject.ref_tag:54
fix.session:"FIX.4.4:CLIENT1->BROKER" and fix.msg_type:"8"
fix.fields.ClOrdID:"ORD-1-42"
fix.raw:*35=G*
```

## Recordings

The flight recorder keeps a compact binary copy of every message and event:

```bash
java -cp ... io.turingfix.observability.recording.RecordingTool recordings/ --session 1 --type REJECT
java -cp ... io.turingfix.observability.recording.RecordingTool recordings/ --ndjson --dictionary FIX44 > replay.ndjson
```

The NDJSON export produces the same documents as the live log, so a recording can be loaded into
Elasticsearch after the fact - drop the file into `logs/` and Filebeat ships it.
