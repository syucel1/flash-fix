# turing-fix

**TuringFix — FIX at machine speed.**

## What it is

Banks, brokers, exchanges and trading firms talk to each other in a common language called
[FIX](https://www.fixtrading.org/) (Financial Information eXchange). When a fund sends an order
to a broker, when the broker routes it to an exchange, and when the fill comes back, those
messages are almost always FIX.

A **FIX engine** is the piece of software that sits between a trading application and the
network and does all the protocol work, so the application can deal with orders and fills
rather than bytes on a socket. It:

- connects to the other side and **logs on**, checking who is on the other end;
- turns messages into the FIX wire format and back again, and **checks they're valid**;
- **numbers every message** and notices when one goes missing, then asks for it again;
- keeps the connection **alive** with heartbeats and spots when the other side has gone quiet;
- **stores what it sent** so it can replay it after a disconnect;
- opens and closes sessions on a **schedule** (for example 08:00–17:00 London, Monday to Friday).

TuringFix is a FIX engine for **Java 21+**.

## Why another FIX engine

The most widely used open-source Java engine, QuickFIX/J, is complete and dependable but was
not built for speed: it creates lots of short-lived objects for every message, and the Java
garbage collector has to stop and clean them up. Those pauses show up as unpredictable delays,
which is exactly what a trading system can't afford.

TuringFix aims for:

- **the same coverage as QuickFIX/J** — FIX 4.0 to 5.0 SP2, FIXT 1.1 and FIX Latest — and the
  same settings files, so switching over is straightforward;
- **zero garbage in steady state** — messages are read and written in place, in reusable
  memory, so the garbage collector has nothing to do and there are no pauses;
- **an order of magnitude lower latency**;
- **the modern binary FIX stack** as well as classic text FIX: Simple Binary Encoding (SBE),
  the Simple Open Framing Header (SOFH) and the FIX Performance Session Layer (FIXP).

## Architecture

![Architecture](docs/diagrams/01-architecture.png)

The engine is built in layers. Orders go down from your application to the counterparty and
executions come back up, and each layer only talks to the one next to it. Everything in the
orange protocol core runs on one thread per session with no allocation once warm, and works
without a network: you feed the session layer messages and a clock, and it tells you what to
send. Dashed boxes are planned. Diagram source:
[`docs/diagrams/01-architecture.dot`](docs/diagrams/01-architecture.dot)
(`dot -Tpng -Gdpi=150 01-architecture.dot -o 01-architecture.png`).

How an inbound order travels up the stack:

1. **Transport** reads bytes off the socket into a reusable off-heap buffer.
2. The **codec** finds where the message starts and ends, checks the checksum and indexes
   every field in place — nothing is copied.
3. **Validation** checks the message against the FIX dictionary (required fields, allowed
   values, repeating groups).
4. The **session layer** checks the sequence number, sender and timestamp, asks for anything
   missing, and only then hands the message on.
5. Your **application** reads the fields it needs straight from the buffer.

Sending works the same way in reverse.

## Status

Work is organised into ten milestones (see the roadmap in the design docs).

| Layer | State |
|---|---|
| Core runtime, zero-GC test harness | done |
| Text FIX codec | done |
| Dictionaries, validation, code generation | done |
| Session layer | done — including resend, hold queue, schedules, acceptance scripts and a model checker |
| Observability (metrics, logs, recorder) | done |
| Engine, transport, API | next |
| Persistence, binary FIX, TLS, performance work | planned |

Because the session layer is "sans-I/O" (no sockets inside it), every session scenario can be
tested quickly and deterministically, without a network.

## Design documentation

| Format | Location |
|---|---|
| Markdown (source of truth) | [`docs/design/`](docs/design/00-index.md) |
| HTML site (navigable) | `docs/site/index.html`: open it locally in a browser |
| PDF (single document) | [`docs/pdf/TuringFix-Design.pdf`](docs/pdf/TuringFix-Design.pdf) |

To rebuild the HTML and PDF after editing the Markdown:

```bash
python3 tools/docs/build_docs.py
```

Requirements: pandoc 3.x, Mermaid CLI (`npm i -g @mermaid-js/mermaid-cli`), Google Chrome or Chromium.

## Building

You need JDK 21 or newer. Everything else comes through the Gradle wrapper.

```bash
./gradlew build          # compile, test, lint
./gradlew test           # tests only
```

## Monitoring

`observability/` has a ready-made local stack - Prometheus and Grafana for metrics,
Filebeat, Elasticsearch and Kibana for the FIX message log:

```bash
cd observability && docker compose up -d
./gradlew :turingfix-observability:runDemo   # demo traffic for the dashboards
```

See `observability/README.md` for the metrics, log format and settings.

## Repository layout

```
build-logic/               Gradle convention plugins shared by all modules
turingfix-core/            core runtime (buffers, rings, clocks, decimals)
turingfix-testkit/         zero-GC test harness (allocation guard, hot-path rules)
turingfix-tagvalue/        tagvalue codec: framer, tokenizers, reader, writer
turingfix-dictionary/      dictionaries, Orchestra, validation, .tfxd files
turingfix-codegen/         decoder/encoder generator
turingfix-messages-fix44/  generated FIX 4.4 codecs
turingfix-session/         session layer: logon, heartbeats, sequencing, resend, schedules
turingfix-observability/   metrics, Prometheus endpoint, flight recorder, ECS logs
observability/             docker-compose stack: Elasticsearch, Kibana, Filebeat, Prometheus, Grafana
docs/design/               design documents (Markdown) + toc.txt navigation order
docs/site/                 generated HTML site
docs/pdf/                  generated PDF
tools/docs/                documentation build script and templates
```
