package io.turingfix.observability.metrics;

import io.turingfix.core.HotPath;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Distribution of non-negative values, usually latencies in nanoseconds. Log-linear buckets:
 * every power of two is split into {@value #SUB_BUCKETS} equal parts, so any recorded value is
 * known to within 12.5% across the whole {@code long} range with under 500 buckets and no
 * configuration. Recording is one atomic add plus two cheap updates; nothing allocates.
 *
 * <p>For Prometheus the fine buckets are folded into a fixed set of cumulative {@code le}
 * boundaries chosen at registration ({@link #exportBounds()}).
 */
@HotPath
public final class Histogram implements Metric {

  static final int SUB_BITS = 3;
  static final int SUB_BUCKETS = 1 << SUB_BITS;
  static final int BUCKETS = (64 - SUB_BITS) * SUB_BUCKETS; // top exponent is 62

  private final String name;
  private final Labels labels;
  private final double unitScale;
  private final long[] exportBounds;
  private final AtomicLongArray counts = new AtomicLongArray(BUCKETS);
  private final AtomicLong count = new AtomicLong();
  private final AtomicLong sum = new AtomicLong();
  private final AtomicLong max = new AtomicLong();

  /**
   * @param unitScale multiplier from recorded units to the exported unit, e.g. 1e-9 to export
   *     nanosecond recordings as seconds
   * @param exportBounds ascending upper bounds, in recorded units, for the Prometheus buckets
   */
  Histogram(String name, Labels labels, double unitScale, long[] exportBounds) {
    this.name = name;
    this.labels = labels;
    this.unitScale = unitScale;
    this.exportBounds = exportBounds.clone();
    for (int i = 1; i < exportBounds.length; i++) {
      if (exportBounds[i] <= exportBounds[i - 1]) {
        throw new IllegalArgumentException("bucket bounds must be ascending");
      }
    }
  }

  /** Records one value; negative values count as zero. */
  public void record(long value) {
    long v = Math.max(0, value);
    counts.incrementAndGet(index(v));
    count.incrementAndGet();
    sum.addAndGet(v);
    long m;
    while (v > (m = max.get()) && !max.compareAndSet(m, v)) {
      // retry
    }
  }

  /** Convenience: records {@code System.nanoTime() - startNanos}. */
  public void recordSince(long startNanos) {
    record(System.nanoTime() - startNanos);
  }

  static int index(long v) {
    if (v < SUB_BUCKETS) {
      return (int) v;
    }
    int exponent = 63 - Long.numberOfLeadingZeros(v); // >= SUB_BITS
    int sub = (int) (v >>> (exponent - SUB_BITS)) & (SUB_BUCKETS - 1);
    return (exponent - SUB_BITS + 1) * SUB_BUCKETS + sub;
  }

  /** Smallest value that lands in bucket {@code i}. */
  static long lowerBound(int i) {
    if (i < SUB_BUCKETS) {
      return i;
    }
    int exponent = i / SUB_BUCKETS + SUB_BITS - 1;
    int sub = i % SUB_BUCKETS;
    return (1L << exponent) + ((long) sub << (exponent - SUB_BITS));
  }

  /** Largest value that lands in bucket {@code i}. */
  static long upperBound(int i) {
    return i + 1 >= BUCKETS ? Long.MAX_VALUE : lowerBound(i + 1) - 1;
  }

  public long count() {
    return count.get();
  }

  public long sum() {
    return sum.get();
  }

  public long max() {
    return max.get();
  }

  public double unitScale() {
    return unitScale;
  }

  public long[] exportBounds() {
    return exportBounds.clone();
  }

  /** A consistent-enough copy for reporting. Allocates; call it from the scraper, not the hot path. */
  public HistogramSnapshot snapshot() {
    long[] copy = new long[BUCKETS];
    for (int i = 0; i < BUCKETS; i++) {
      copy[i] = counts.get(i);
    }
    return new HistogramSnapshot(copy, count.get(), sum.get(), max.get());
  }

  /** Clears everything (tests and benchmarks; Prometheus histograms are never reset). */
  public void reset() {
    for (int i = 0; i < BUCKETS; i++) {
      counts.set(i, 0);
    }
    count.set(0);
    sum.set(0);
    max.set(0);
  }

  @Override
  public String name() {
    return name;
  }

  @Override
  public Labels labels() {
    return labels;
  }

  @Override
  public MetricType type() {
    return MetricType.HISTOGRAM;
  }

  /** Bounds 1, 2, 5, 10, 20, 50 ... from {@code from} up to and including {@code to}. */
  public static long[] decadeBounds(long from, long to) {
    long[] steps = {1, 2, 5};
    java.util.List<Long> out = new java.util.ArrayList<>();
    for (long decade = 1; decade > 0 && decade <= to; decade *= 10) {
      for (long s : steps) {
        long b = decade * s;
        if (b >= from && b <= to) {
          out.add(b);
        }
      }
    }
    return out.stream().mapToLong(Long::longValue).toArray();
  }

  /** Default latency buckets: 1 µs to 10 s in nanoseconds. */
  public static final long[] LATENCY_NANOS = decadeBounds(1_000, 10_000_000_000L);
}
