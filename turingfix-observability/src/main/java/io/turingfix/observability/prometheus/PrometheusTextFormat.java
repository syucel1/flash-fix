package io.turingfix.observability.prometheus;

import io.turingfix.observability.metrics.Counter;
import io.turingfix.observability.metrics.FunctionCounter;
import io.turingfix.observability.metrics.FunctionGauge;
import io.turingfix.observability.metrics.Gauge;
import io.turingfix.observability.metrics.Histogram;
import io.turingfix.observability.metrics.HistogramSnapshot;
import io.turingfix.observability.metrics.Labels;
import io.turingfix.observability.metrics.Metric;
import io.turingfix.observability.metrics.MetricRegistry;
import io.turingfix.observability.metrics.MetricType;
import java.math.BigDecimal;

/**
 * Prometheus text exposition format, version 0.0.4 - what every Prometheus server, the Grafana
 * Agent and the OpenTelemetry collector's prometheus receiver can scrape.
 *
 * <pre>
 * # HELP turingfix_messages_total Messages by direction
 * # TYPE turingfix_messages_total counter
 * turingfix_messages_total{direction="in"} 1027
 * </pre>
 *
 * Runs on the scrape thread and allocates freely; metric updates are unaffected.
 */
public final class PrometheusTextFormat {

  public static final String CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

  private PrometheusTextFormat() {}

  public static String write(MetricRegistry registry) {
    StringBuilder sb = new StringBuilder(8 * 1024);
    write(registry, sb);
    return sb.toString();
  }

  public static void write(MetricRegistry registry, StringBuilder out) {
    for (MetricRegistry.Family family : registry.families()) {
      if (family.members().isEmpty()) {
        continue;
      }
      out.append("# HELP ").append(family.name()).append(' ');
      escapeHelp(family.help(), out);
      out.append('\n');
      out.append("# TYPE ").append(family.name()).append(' ').append(family.type().exposition()).append('\n');
      for (Metric m : family.members()) {
        if (family.type() == MetricType.HISTOGRAM) {
          histogram((Histogram) m, out);
        } else {
          sample(m.name(), m.labels(), null, null, value(m), out);
        }
      }
    }
  }

  private static double value(Metric m) {
    return switch (m) {
      case Counter c -> c.get();
      case Gauge g -> g.get();
      case FunctionCounter f -> f.get();
      case FunctionGauge f -> f.get();
      case Histogram h -> h.count();
    };
  }

  private static void histogram(Histogram h, StringBuilder out) {
    HistogramSnapshot s = h.snapshot();
    double scale = h.unitScale();
    for (long bound : h.exportBounds()) {
      sample(h.name() + "_bucket", h.labels(), "le", formatBound(bound, scale), s.countAtOrBelow(bound), out);
    }
    sample(h.name() + "_bucket", h.labels(), "le", "+Inf", s.count(), out);
    sample(h.name() + "_sum", h.labels(), null, null, s.sum() * scale, out);
    sample(h.name() + "_count", h.labels(), null, null, s.count(), out);
  }

  private static void sample(String name, Labels labels, String extraName, String extraValue, double value, StringBuilder out) {
    out.append(name);
    if (!labels.isEmpty() || extraName != null) {
      out.append('{');
      boolean first = true;
      for (int i = 0; i < labels.size(); i++) {
        if (!first) {
          out.append(',');
        }
        first = false;
        out.append(labels.name(i)).append("=\"");
        escapeLabelValue(labels.value(i), out);
        out.append('"');
      }
      if (extraName != null) {
        if (!first) {
          out.append(',');
        }
        out.append(extraName).append("=\"").append(extraValue).append('"');
      }
      out.append('}');
    }
    out.append(' ').append(formatValue(value)).append('\n');
  }

  /** {@code bound * scale} in plain decimal: 1000 ns at 1e-9 is "0.000001", not "1.0000000000000002E-6". */
  static String formatBound(long bound, double scale) {
    return new BigDecimal(bound)
        .multiply(new BigDecimal(Double.toString(scale)))
        .stripTrailingZeros()
        .toPlainString();
  }

  /** Integers without a decimal point, everything else in Java's shortest round-trip form. */
  static String formatValue(double v) {
    if (Double.isNaN(v)) {
      return "NaN";
    }
    if (Double.isInfinite(v)) {
      return v > 0 ? "+Inf" : "-Inf";
    }
    if (v == Math.rint(v) && Math.abs(v) < 1e15) {
      return Long.toString((long) v);
    }
    return Double.toString(v);
  }

  static void escapeHelp(String s, StringBuilder out) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        default -> out.append(c);
      }
    }
  }

  static void escapeLabelValue(String s, StringBuilder out) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '\\' -> out.append("\\\\");
        case '"' -> out.append("\\\"");
        case '\n' -> out.append("\\n");
        default -> out.append(c);
      }
    }
  }
}
