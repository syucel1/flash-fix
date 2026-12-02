package io.turingfix.observability.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.testkit.AllocationGuard;
import java.util.Arrays;
import java.util.Random;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;

class HistogramTest {

  private final MetricRegistry registry = new MetricRegistry();

  @Test
  void bucketsTileTheWholeRange() {
    for (int i = 0; i < Histogram.BUCKETS - 1; i++) {
      assertThat(Histogram.index(Histogram.lowerBound(i))).isEqualTo(i);
      assertThat(Histogram.index(Histogram.upperBound(i))).isEqualTo(i);
      assertThat(Histogram.lowerBound(i + 1)).isEqualTo(Histogram.upperBound(i) + 1);
    }
    assertThat(Histogram.index(Long.MAX_VALUE)).isEqualTo(Histogram.BUCKETS - 1);
    assertThat(Histogram.upperBound(Histogram.BUCKETS - 1)).isEqualTo(Long.MAX_VALUE);
  }

  @Property(tries = 2000)
  void everyValueLandsInABucketThatContainsIt(@ForAll @LongRange(min = 0) long v) {
    int i = Histogram.index(v);
    assertThat(v).isBetween(Histogram.lowerBound(i), Histogram.upperBound(i));
    if (v >= Histogram.SUB_BUCKETS) {
      assertThat((double) (Histogram.upperBound(i) - v) / v).isLessThan(0.125);
    }
  }

  @Test
  void percentilesAreCloseAndNeverLow() {
    Histogram h = registry.latency("test_latency_seconds", "test");
    Random r = new Random(1);
    long[] values = new long[50_000];
    for (int i = 0; i < values.length; i++) {
      values[i] = 500 + (long) (r.nextDouble() * r.nextDouble() * 2_000_000);
      h.record(values[i]);
    }
    Arrays.sort(values);
    HistogramSnapshot s = h.snapshot();
    for (double q : new double[] {0.5, 0.9, 0.99, 0.999}) {
      long exact = values[(int) Math.ceil(q * values.length) - 1];
      assertThat(s.valueAt(q)).as("p" + q).isGreaterThanOrEqualTo(exact).isLessThanOrEqualTo((long) (exact * 1.125) + 1);
    }
    assertThat(s.valueAt(1.0)).isEqualTo(values[values.length - 1]);
    assertThat(s.count()).isEqualTo(values.length);
    assertThat(s.max()).isEqualTo(values[values.length - 1]);
    assertThat(s.mean()).isCloseTo(Arrays.stream(values).average().orElseThrow(), org.assertj.core.data.Offset.offset(1.0));
  }

  @Test
  void cumulativeCountsNeverOvercount() {
    Histogram h = registry.latency("cum_latency_seconds", "test");
    for (long v = 0; v < 10_000; v += 7) {
      h.record(v);
    }
    HistogramSnapshot s = h.snapshot();
    long previous = 0;
    for (long bound : new long[] {10, 100, 1000, 5000, 9999, Long.MAX_VALUE}) {
      long exact = (bound >= 9999 ? 9999 : bound) / 7 + 1;
      long n = s.countAtOrBelow(bound);
      assertThat(n).isLessThanOrEqualTo(Math.min(exact, s.count())).isGreaterThanOrEqualTo(previous);
      previous = n;
    }
    assertThat(s.countAtOrBelow(Long.MAX_VALUE)).isEqualTo(s.count());
  }

  @Test
  void emptyAndNegative() {
    Histogram h = registry.latency("empty_latency_seconds", "test");
    assertThat(h.snapshot().valueAt(0.99)).isZero();
    assertThat(h.snapshot().mean()).isZero();
    h.record(-5);
    assertThat(h.count()).isEqualTo(1);
    assertThat(h.max()).isZero();
    h.reset();
    assertThat(h.count()).isZero();
  }

  @Test
  void decadeBounds() {
    assertThat(Histogram.decadeBounds(1, 100)).containsExactly(1, 2, 5, 10, 20, 50, 100);
    assertThat(Histogram.LATENCY_NANOS[0]).isEqualTo(1_000);
    assertThat(Histogram.LATENCY_NANOS[Histogram.LATENCY_NANOS.length - 1]).isEqualTo(10_000_000_000L);
  }

  @Test
  void recordingDoesNotAllocate() {
    Histogram h = registry.latency("alloc_latency_seconds", "test");
    Counter c = registry.counter("alloc_total", "test");
    long[] v = {1};
    AllocationGuard.assertNoAllocation(
        () -> {
          h.record(v[0] = v[0] * 31 + 7 & 0xFFFFFF);
          c.inc();
        });
  }
}
