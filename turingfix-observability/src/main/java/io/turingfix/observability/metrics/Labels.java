package io.turingfix.observability.metrics;

import java.util.Arrays;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An immutable, ordered set of label name/value pairs. Labels are bound once, when a metric is
 * registered - never per update - so the hot path never builds strings.
 *
 * <pre>{@code Labels.of("session", "FIX.4.4:CLIENT->BROKER", "direction", "in")}</pre>
 */
public final class Labels {

  public static final Labels NONE = new Labels(new String[0]);

  private static final Pattern NAME = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

  private final String[] pairs; // name0, value0, name1, value1, ...

  private Labels(String[] pairs) {
    this.pairs = pairs;
  }

  /** Alternating names and values. */
  public static Labels of(String... namesAndValues) {
    if (namesAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("labels come in name/value pairs");
    }
    String[] copy = namesAndValues.clone();
    for (int i = 0; i < copy.length; i += 2) {
      String name = Objects.requireNonNull(copy[i], "label name");
      Objects.requireNonNull(copy[i + 1], "value of label " + name);
      if (!NAME.matcher(name).matches() || name.startsWith("__")) {
        throw new IllegalArgumentException("bad label name: " + name);
      }
      for (int j = 0; j < i; j += 2) {
        if (copy[j].equals(name)) {
          throw new IllegalArgumentException("label " + name + " given twice");
        }
      }
    }
    return copy.length == 0 ? NONE : new Labels(copy);
  }

  /** These labels plus more; the extra names must not already be present. */
  public Labels and(String... namesAndValues) {
    String[] all = Arrays.copyOf(pairs, pairs.length + namesAndValues.length);
    System.arraycopy(namesAndValues, 0, all, pairs.length, namesAndValues.length);
    return of(all);
  }

  public int size() {
    return pairs.length / 2;
  }

  public String name(int i) {
    return pairs[2 * i];
  }

  public String value(int i) {
    return pairs[2 * i + 1];
  }

  /** Value of the label called {@code name}, or null. */
  public String get(String name) {
    for (int i = 0; i < pairs.length; i += 2) {
      if (pairs[i].equals(name)) {
        return pairs[i + 1];
      }
    }
    return null;
  }

  public boolean isEmpty() {
    return pairs.length == 0;
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof Labels l && Arrays.equals(pairs, l.pairs);
  }

  @Override
  public int hashCode() {
    return Arrays.hashCode(pairs);
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder("{");
    for (int i = 0; i < pairs.length; i += 2) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(pairs[i]).append("=\"").append(pairs[i + 1]).append('"');
    }
    return sb.append('}').toString();
  }
}
