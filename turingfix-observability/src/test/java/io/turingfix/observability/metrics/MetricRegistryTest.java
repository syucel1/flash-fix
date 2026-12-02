package io.turingfix.observability.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class MetricRegistryTest {

  private final MetricRegistry registry = new MetricRegistry("turingfix_", Labels.of("engine", "e1"));

  @Test
  void registrationIsIdempotent() {
    Counter a = registry.counter("messages_total", "Messages", "direction", "in");
    Counter b = registry.counter("messages_total", "Messages", "direction", "in");
    Counter out = registry.counter("messages_total", "Messages", "direction", "out");
    assertThat(a).isSameAs(b).isNotSameAs(out);
    a.inc();
    a.add(4);
    a.add(-10);
    assertThat(b.get()).isEqualTo(5);
    assertThat(a.name()).isEqualTo("turingfix_messages_total");
    assertThat(a.labels()).isEqualTo(Labels.of("engine", "e1", "direction", "in"));
  }

  @Test
  void familiesGroupLabelSets() {
    registry.counter("messages_total", "Messages", "direction", "in");
    registry.counter("messages_total", "Messages", "direction", "out");
    registry.gauge("sessions", "Sessions logged on");
    List<MetricRegistry.Family> families = registry.families();
    assertThat(families).extracting(MetricRegistry.Family::name).containsExactly("turingfix_messages_total", "turingfix_sessions");
    assertThat(families.get(0).members()).hasSize(2);
    assertThat(families.get(1).type()).isEqualTo(MetricType.GAUGE);
  }

  @Test
  void typeClashesAndBadNamesAreRejected() {
    registry.counter("x_total", "x");
    assertThatThrownBy(() -> registry.gauge("x_total", "x")).hasMessageContaining("already a COUNTER");
    assertThatThrownBy(() -> registry.counter("bad-name", "x")).hasMessageContaining("bad metric name");
    assertThatThrownBy(() -> Labels.of("__reserved", "x")).hasMessageContaining("bad label name");
    assertThatThrownBy(() -> Labels.of("a", "1", "a", "2")).hasMessageContaining("given twice");
    assertThatThrownBy(() -> Labels.of("odd")).hasMessageContaining("pairs");
  }

  @Test
  void gaugesAndFunctions() {
    Gauge g = registry.gauge("queue_depth", "Depth");
    g.set(10);
    g.inc();
    g.dec();
    g.add(-3);
    assertThat(g.get()).isEqualTo(7);
    long[] source = {41};
    FunctionCounter fc = registry.counter("dropped_total", "Drops", () -> source[0]);
    source[0]++;
    assertThat(fc.get()).isEqualTo(42);
    FunctionGauge fg = registry.gauge("fill_ratio", "Fill", () -> 0.25);
    assertThat(fg.get()).isEqualTo(0.25);
  }

  @Test
  void findAndRemove() {
    Counter c = registry.counter("rejects_total", "Rejects", "reason", "5");
    assertThat(registry.find("turingfix_rejects_total", Labels.of("reason", "5"))).isSameAs(c);
    assertThat(registry.remove(c)).isTrue();
    assertThat(registry.remove(c)).isFalse();
    assertThat(registry.find("turingfix_rejects_total", Labels.of("reason", "5"))).isNull();
  }

  @Test
  void jvmMetricsRegister() {
    JvmMetrics.register(registry);
    assertThat(registry.families())
        .extracting(MetricRegistry.Family::name)
        .contains("turingfix_jvm_gc_collections_total", "turingfix_jvm_memory_used_bytes", "turingfix_process_uptime_seconds");
    FunctionGauge threads = (FunctionGauge) registry.find("turingfix_jvm_threads_live", Labels.NONE);
    assertThat(threads.get()).isPositive();
  }

  @Test
  void labelsToString() {
    assertThat(Labels.of("a", "1", "b", "x").toString()).isEqualTo("{a=\"1\",b=\"x\"}");
    assertThat(Labels.of("a", "1").get("a")).isEqualTo("1");
    assertThat(Labels.of("a", "1").get("z")).isNull();
  }
}
