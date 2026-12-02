// Root project only aggregates; modules apply the conventions from build-logic.

tasks.register("docs", Exec::class) {
    group = "documentation"
    description = "Rebuilds the design site and PDF (needs pandoc, mermaid-cli and Chrome)."
    commandLine("python3", "tools/docs/build_docs.py")
}
