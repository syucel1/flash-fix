package io.turingfix.codegen;

/** Tiny indenting source builder; two spaces per level, like the rest of the code base. */
final class JavaWriter {

  private final StringBuilder out = new StringBuilder(16 * 1024);
  private int indent;

  JavaWriter line(String s) {
    if (!s.isEmpty()) {
      out.append("  ".repeat(indent));
    }
    out.append(s).append('\n');
    return this;
  }

  JavaWriter line() {
    out.append('\n');
    return this;
  }

  /** Writes {@code s} and opens a block: "class X {" then indent. */
  JavaWriter open(String s) {
    line(s);
    indent++;
    return this;
  }

  JavaWriter close() {
    return close("}");
  }

  JavaWriter close(String s) {
    indent--;
    return line(s);
  }

  JavaWriter javadoc(String text) {
    return line("/** " + text + " */");
  }

  @Override
  public String toString() {
    return out.toString();
  }
}
