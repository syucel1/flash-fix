package io.turingfix.observability.prometheus;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.observability.metrics.Histogram;
import io.turingfix.observability.metrics.Labels;
import io.turingfix.observability.metrics.MetricRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

class PrometheusTextFormatTest {

  private final MetricRegistry registry = new MetricRegistry("turingfix_", Labels.of("engine", "e1"));

  @Test
  void countersAndGauges() {
    registry.counter("messages_total", "Messages by direction", "direction", "in").add(1027);
    registry.counter("messages_total", "Messages by direction", "direction", "out").add(3);
    registry.gauge("fill_ratio", "Ring fill", () -> 0.25);
    assertThat(PrometheusTextFormat.write(registry))
        .isEqualTo(
            """
            # HELP turingfix_messages_total Messages by direction
            # TYPE turingfix_messages_total counter
            turingfix_messages_total{engine="e1",direction="in"} 1027
            turingfix_messages_total{engine="e1",direction="out"} 3
            # HELP turingfix_fill_ratio Ring fill
            # TYPE turingfix_fill_ratio gauge
            turingfix_fill_ratio{engine="e1"} 0.25
            """);
  }

  @Test
  void histogramBucketsAreCumulativeAndInSeconds() {
    Histogram h = registry.latency("decode_latency_seconds", "Decode latency", "msg_type", "D");
    for (int i = 0; i < 1000; i++) {
      h.record(1_500 + i * 10L); // 1.5 - 11.5 µs
    }
    h.record(3_000_000); // 3 ms
    List<String> lines = PrometheusTextFormat.write(registry).lines().toList();
    assertThat(lines).contains(
        "# TYPE turingfix_decode_latency_seconds histogram",
        "turingfix_decode_latency_seconds_bucket{engine=\"e1\",msg_type=\"D\",le=\"0.000001\"} 0",
        "turingfix_decode_latency_seconds_bucket{engine=\"e1\",msg_type=\"D\",le=\"0.00002\"} 1000",
        "turingfix_decode_latency_seconds_bucket{engine=\"e1\",msg_type=\"D\",le=\"0.005\"} 1001",
        "turingfix_decode_latency_seconds_bucket{engine=\"e1\",msg_type=\"D\",le=\"+Inf\"} 1001",
        "turingfix_decode_latency_seconds_sum{engine=\"e1\",msg_type=\"D\"} 0.009495",
        "turingfix_decode_latency_seconds_count{engine=\"e1\",msg_type=\"D\"} 1001");
    long previous = -1;
    for (String line : lines) {
      if (line.contains("_bucket{")) {
        long n = Long.parseLong(line.substring(line.lastIndexOf(' ') + 1));
        assertThat(n).isGreaterThanOrEqualTo(previous);
        previous = n;
      }
    }
  }

  @Test
  void escaping() {
    registry.gauge("odd", "Help with \\ and\nnewline", () -> Double.NaN, "path", "C:\\x \"q\"");
    assertThat(PrometheusTextFormat.write(registry))
        .contains("# HELP turingfix_odd Help with \\\\ and\\nnewline\n")
        .contains("turingfix_odd{engine=\"e1\",path=\"C:\\\\x \\\"q\\\"\"} NaN\n");
  }

  @Test
  void valueFormatting() {
    assertThat(PrometheusTextFormat.formatValue(3)).isEqualTo("3");
    assertThat(PrometheusTextFormat.formatValue(-2.5)).isEqualTo("-2.5");
    assertThat(PrometheusTextFormat.formatValue(Double.POSITIVE_INFINITY)).isEqualTo("+Inf");
    assertThat(PrometheusTextFormat.formatValue(1e20)).isEqualTo("1.0E20");
    assertThat(PrometheusTextFormat.formatBound(250_000, 1e-9)).isEqualTo("0.00025");
    assertThat(PrometheusTextFormat.formatBound(10, 1)).isEqualTo("10");
  }

  @Test
  void emptyRegistryWritesNothing() {
    assertThat(PrometheusTextFormat.write(new MetricRegistry())).isEmpty();
  }
}
