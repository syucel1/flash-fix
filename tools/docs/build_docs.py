#!/usr/bin/env python3
"""Build the TuringFix design documentation.

Inputs
  docs/design/toc.txt          ordered list of Markdown pages (one path per line,
                               relative to docs/design; '#' starts a comment;
                               a line '## Title' starts a navigation section)
  docs/design/**/*.md          the pages themselves

Outputs
  docs/site/                   multi-page HTML site (open docs/site/index.html)
  docs/pdf/TuringFix-Design.pdf  single PDF of all pages, in toc order

Requirements
  pandoc >= 3.0, Node + @mermaid-js/mermaid-cli (mmdc), Google Chrome or Chromium.

Usage
  python3 tools/docs/build_docs.py [--no-pdf] [--chrome PATH] [--mmdc PATH]

Mermaid diagrams (```mermaid fenced blocks) are rendered to SVG once and cached
by content hash under docs/site/diagrams/, so rebuilding is cheap and the
output is deterministic.
"""
from __future__ import annotations

import argparse
import hashlib
import html
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "design"
SITE = ROOT / "docs" / "site"
PDF_DIR = ROOT / "docs" / "pdf"
ASSETS = Path(__file__).resolve().parent / "assets"
DIAGRAMS = SITE / "diagrams"

MERMAID_RE = re.compile(r"^```mermaid[ \t]*\n(.*?)^```[ \t]*$", re.S | re.M)
TITLE_RE = re.compile(r"^#\s+(.+?)\s*$", re.M)


@dataclass
class Page:
    rel: str          # e.g. "03-architecture.md" or "adr/0001-language.md"
    title: str
    section: str

    @property
    def html_rel(self) -> str:
        return self.rel[:-3] + ".html"


def run(cmd: list[str], **kw) -> subprocess.CompletedProcess:
    r = subprocess.run(cmd, text=True, capture_output=True, **kw)
    if r.returncode != 0:
        sys.exit(f"command failed: {cmd[0]}\n{r.stderr[-2000:]}")
    return r


def read_toc() -> list[Page]:
    pages: list[Page] = []
    section = "Overview"
    for raw in (SRC / "toc.txt").read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or (line.startswith("#") and not line.startswith("## ")):
            continue
        if line.startswith("## "):
            section = line[3:].strip()
            continue
        path = SRC / line
        if not path.exists():
            sys.exit(f"toc.txt lists missing page: {line}")
        m = TITLE_RE.search(path.read_text(encoding="utf-8"))
        pages.append(Page(line, m.group(1) if m else line, section))
    return pages


MERMAID_THEMES = {
    "light": {
        "theme": "base",
        "themeVariables": {
            "fontFamily": "Inter, Segoe UI, Helvetica, Arial, sans-serif", "fontSize": "15px",
            "background": "transparent",
            "primaryColor": "#eef2ff", "primaryBorderColor": "#6366f1", "primaryTextColor": "#0f172a",
            "secondaryColor": "#ecfeff", "secondaryBorderColor": "#06b6d4", "secondaryTextColor": "#0f172a",
            "tertiaryColor": "#f8fafc", "tertiaryBorderColor": "#cbd5e1", "tertiaryTextColor": "#0f172a",
            "lineColor": "#64748b", "textColor": "#0f172a",
            "clusterBkg": "#f8fafc", "clusterBorder": "#cbd5e1",
            "actorBkg": "#eef2ff", "actorBorder": "#6366f1", "actorTextColor": "#0f172a", "actorLineColor": "#94a3b8",
            "signalColor": "#334155", "signalTextColor": "#0f172a",
            "noteBkgColor": "#fef9c3", "noteBorderColor": "#eab308", "noteTextColor": "#0f172a",
            "labelBoxBkgColor": "#eef2ff", "labelBoxBorderColor": "#6366f1", "labelTextColor": "#0f172a",
            "loopTextColor": "#0f172a", "activationBkgColor": "#e0e7ff", "activationBorderColor": "#6366f1",
            "sequenceNumberColor": "#ffffff",
        },
    },
    "dark": {
        "theme": "base",
        "themeVariables": {
            "darkMode": True,
            "fontFamily": "Inter, Segoe UI, Helvetica, Arial, sans-serif", "fontSize": "15px",
            "background": "transparent",
            "primaryColor": "#1e293b", "primaryBorderColor": "#818cf8", "primaryTextColor": "#e2e8f0",
            "secondaryColor": "#0c2a33", "secondaryBorderColor": "#22d3ee", "secondaryTextColor": "#e2e8f0",
            "tertiaryColor": "#111827", "tertiaryBorderColor": "#334155", "tertiaryTextColor": "#e2e8f0",
            "lineColor": "#94a3b8", "textColor": "#e2e8f0",
            "clusterBkg": "#0f172a", "clusterBorder": "#334155",
            "actorBkg": "#1e293b", "actorBorder": "#818cf8", "actorTextColor": "#e2e8f0", "actorLineColor": "#475569",
            "signalColor": "#cbd5e1", "signalTextColor": "#e2e8f0",
            "noteBkgColor": "#3b2f0b", "noteBorderColor": "#ca8a04", "noteTextColor": "#fde68a",
            "labelBoxBkgColor": "#1e293b", "labelBoxBorderColor": "#818cf8", "labelTextColor": "#e2e8f0",
            "loopTextColor": "#e2e8f0", "activationBkgColor": "#312e81", "activationBorderColor": "#818cf8",
            "sequenceNumberColor": "#0f172a", "edgeLabelBackground": "#0f172a",
            "stateBkg": "#1e293b", "stateLabelColor": "#e2e8f0", "compositeBackground": "#0f172a",
            "altBackground": "#111827", "transitionColor": "#94a3b8", "transitionLabelColor": "#e2e8f0",
        },
    },
}


def render_mermaid(src: str, mmdc: str, variant: str) -> str:
    """Render one Mermaid diagram to SVG in a theme variant; return file name under diagrams/."""
    digest = hashlib.sha256((variant + "\0" + src).encode()).hexdigest()[:16]
    name = f"mmd-{digest}-{variant}.svg"
    out = DIAGRAMS / name
    if out.exists():
        return name
    DIAGRAMS.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        inp = Path(td) / "d.mmd"
        inp.write_text(src, encoding="utf-8")
        cfg = Path(td) / "puppeteer.json"
        cfg.write_text(json.dumps({"args": ["--no-sandbox"]}))
        mcfg = Path(td) / "mermaid.json"
        conf = dict(MERMAID_THEMES[variant])
        conf["flowchart"] = {"htmlLabels": False, "curve": "basis"}
        conf["sequence"] = {"mirrorActors": False, "wrap": True, "width": 170, "actorMargin": 40,
                            "messageFontSize": 14, "noteFontSize": 13, "actorFontSize": 14}
        mcfg.write_text(json.dumps(conf))
        run([mmdc, "-i", str(inp), "-o", str(out), "-p", str(cfg), "-c", str(mcfg),
             "-b", "transparent"])
    return name


def svg_width(name: str) -> float:
    head = (DIAGRAMS / name).read_text(encoding="utf-8")[:4000]
    m = re.search(r'viewBox="[-\d.]+ [-\d.]+ ([\d.]+) [\d.]+"', head)
    return float(m.group(1)) if m else 0.0


def preprocess(text: str, page: Page, mmdc: str, prefix: str, variants=("light", "dark")) -> str:
    """Replace mermaid fences with theme-aware <img> tags pointing at rendered SVGs.

    Diagrams wider than the text column keep their natural size (readable text) and
    scroll horizontally on the site; the PDF scales them to the page width.
    """
    def repl(m: re.Match) -> str:
        imgs, wide = [], False
        for v in variants:
            name = render_mermaid(m.group(1), mmdc, v)
            w = svg_width(name)
            shown = w * 0.72                      # comfortable reading scale
            wide = wide or shown > 860
            cls = f"only-{v}" if len(variants) > 1 else ""
            size = f' width="{int(shown)}"' if w and shown > 860 and len(variants) > 1 else ""
            imgs.append(f'<a class="{cls}" href="{prefix}diagrams/{name}" target="_blank" title="Open full size">'
                        f'<img src="{prefix}diagrams/{name}"{size} alt="diagram"></a>')
        fig_cls = "diagram wide" if wide and len(variants) > 1 else "diagram"
        return f'\n<figure class="{fig_cls}">' + "".join(imgs) + "</figure>\n"
    return MERMAID_RE.sub(repl, text)


def nav_html(pages: list[Page], current: Page | None, prefix: str) -> str:
    out, section = [], None
    for p in pages:
        if p.section != section:
            if section is not None:
                out.append("</ul></div>")
            section = p.section
            out.append(f'<div class="navgroup"><h4>{html.escape(section)}</h4><ul>')
        cls = ' class="current"' if current and p.rel == current.rel else ""
        out.append(f'<li{cls}><a href="{prefix}{p.html_rel}">{html.escape(p.title)}</a></li>')
    out.append("</ul></div>")
    return "\n".join(out)


def fix_links(body: str) -> str:
    # Inter-page links authored as .md become .html in the site.
    return re.sub(r'href="([^"#:]+?)\.md(#[^"]*)?"', lambda m: f'href="{m.group(1)}.html{m.group(2) or ""}"', body)


def build_site(pages: list[Page], mmdc: str) -> None:
    template = (ASSETS / "page.html").read_text(encoding="utf-8")
    SITE.mkdir(parents=True, exist_ok=True)
    (SITE / "style.css").write_text((ASSETS / "style.css").read_text(encoding="utf-8") + "\n" +
                                   (ASSETS / "components.css").read_text(encoding="utf-8"), encoding="utf-8")
    shutil.copy(ASSETS / "site.js", SITE / "site.js")
    for i, page in enumerate(pages):
        depth = page.rel.count("/")
        prefix = "../" * depth
        text = preprocess((SRC / page.rel).read_text(encoding="utf-8"), page, mmdc, prefix)
        body = run(["pandoc", "-f", "gfm+attributes+footnotes", "-t", "html5",
                    "--toc", "--toc-depth=3", "--template", str(ASSETS / "fragment.html")],
                   input=text).stdout
        body = fix_links(body)
        prev_link = f'<a class="prev" href="{prefix}{pages[i-1].html_rel}">← {html.escape(pages[i-1].title)}</a>' if i > 0 else "<span></span>"
        next_link = f'<a class="next" href="{prefix}{pages[i+1].html_rel}">{html.escape(pages[i+1].title)} →</a>' if i + 1 < len(pages) else "<span></span>"
        doc = (template.replace("{{title}}", html.escape(page.title))
                       .replace("{{prefix}}", prefix)
                       .replace("{{nav}}", nav_html(pages, page, prefix))
                       .replace("{{body}}", body)
                       .replace("{{prev}}", prev_link)
                       .replace("{{next}}", next_link)
                       .replace("{{section}}", html.escape(page.section)))
        out = SITE / page.html_rel
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(doc, encoding="utf-8")
    # The first page of the toc doubles as the landing page.
    index = (SITE / pages[0].html_rel).read_text(encoding="utf-8")
    if pages[0].html_rel != "index.html":
        (SITE / "index.html").write_text(index, encoding="utf-8")
    # Remove diagrams that are no longer referenced.
    used = set()
    for f in SITE.rglob("*.html"):
        used.update(re.findall(r"diagrams/(mmd-[0-9a-f]+-(?:light|dark)\.svg)", f.read_text(encoding="utf-8")))
    if DIAGRAMS.exists():
        for svg in DIAGRAMS.glob("*.svg"):
            if svg.name not in used:
                svg.unlink()


def build_pdf(pages: list[Page], mmdc: str, chrome: str) -> None:
    PDF_DIR.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as td:
        tdp = Path(td)
        files = []
        for page in pages:
            text = preprocess((SRC / page.rel).read_text(encoding="utf-8"), page, mmdc, str(SITE) + "/", ("light",))
            # --file-scope ids are derived from the path, so flatten it but keep
            # cross-references working by rewriting links the same way.
            flat = page.rel.replace("/", "__")
            text = re.sub(r"\]\((?!https?:)([^)#]+?\.md)", lambda m: "](" + os.path.normpath(
                os.path.join(os.path.dirname(page.rel), m.group(1))).replace("/", "__"), text)
            dst = tdp / flat
            dst.write_text(text, encoding="utf-8")
            files.append(str(dst))
        combined = tdp / "combined.html"
        run(["pandoc", "-f", "gfm+attributes+footnotes", "-t", "html5", "--standalone",
             "--file-scope", "--toc", "--toc-depth=2",
             "--metadata", "title=TuringFix — Design Documentation", "--metadata", "toc-title=Contents",
             "--css", str(ASSETS / "print.css"), "--css", str(ASSETS / "components.css"), "--embed-resources",
             "-o", str(combined)] + files, cwd=td)
        pdf = PDF_DIR / "TuringFix-Design.pdf"
        run([chrome, "--headless=new", "--no-sandbox", "--disable-gpu",
             "--no-pdf-header-footer", f"--print-to-pdf={pdf}", combined.as_uri()])
    print(f"PDF: {pdf.relative_to(ROOT)}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--no-pdf", action="store_true")
    ap.add_argument("--chrome", default=shutil.which("google-chrome") or shutil.which("chromium") or "chromium")
    ap.add_argument("--mmdc", default=shutil.which("mmdc") or "mmdc")
    args = ap.parse_args()
    pages = read_toc()
    build_site(pages, args.mmdc)
    print(f"Site: {len(pages)} pages -> {SITE.relative_to(ROOT)}/index.html")
    if not args.no_pdf:
        build_pdf(pages, args.mmdc, args.chrome)


if __name__ == "__main__":
    main()
