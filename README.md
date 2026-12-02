# turing-fix

**TuringFix — FIX at machine speed.**

TuringFix is a low-latency, **zero-GC** [FIX protocol](https://www.fixtrading.org/) engine for **Java 21+**. It aims to be as complete as QuickFIX/J (FIX 4.0–5.0 SP2, FIXT 1.1, FIX Latest), configurable with the same settings files, and an order of magnitude faster, with no garbage collection in steady state. It also natively supports the FIX Trading Community's high-performance stack: Simple Binary Encoding (SBE), the Simple Open Framing Header (SOFH) and the FIX Performance Session Layer (FIXP).

> **Status:** early implementation (milestone M1, core runtime). See the design documentation and roadmap below.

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
turingfix-observability/   metrics, Prometheus endpoint, flight recorder, ECS logs
observability/             docker-compose stack: Elasticsearch, Kibana, Filebeat, Prometheus, Grafana
docs/design/               design documents (Markdown) + toc.txt navigation order
docs/site/                 generated HTML site
docs/pdf/                  generated PDF
tools/docs/                documentation build script and templates
```
