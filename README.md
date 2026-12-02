# turing-fix

**TuringFix — FIX at machine speed.**

TuringFix is a low-latency, **zero-GC** [FIX protocol](https://www.fixtrading.org/) engine for **Java 21+**. It aims to be as complete as QuickFIX/J (FIX 4.0–5.0 SP2, FIXT 1.1, FIX Latest), configurable with the same settings files, and an order of magnitude faster, with no garbage collection in steady state. It also natively supports the FIX Trading Community's high-performance stack: Simple Binary Encoding (SBE), the Simple Open Framing Header (SOFH) and the FIX Performance Session Layer (FIXP).

> **Status:** design phase. No engine code yet. See the design documentation below.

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

## Repository layout (design phase)

```
docs/design/     design documents (Markdown) + toc.txt navigation order
docs/site/       generated HTML site
docs/pdf/        generated PDF
tools/docs/      documentation build script and templates
```
