package io.turingfix.observability.metrics;

/** Frozen copy of a {@link Histogram}, with percentile and cumulative-count queries. */
public final class HistogramSnapshot {

  private final long[] counts;
  private final long count;
  private final long sum;
  private final long max;

  HistogramSnapshot(long[] counts, long count, long sum, long max) {
    this.counts = counts;
    this.count = count;
    this.sum = sum;
    this.max = max;
  }

  public long count() {
    return count;
  }

  public long sum() {
    return sum;
  }

  public long max() {
    return max;
  }

  public double mean() {
    return count == 0 ? 0 : (double) sum / count;
  }

  /**
   * Value at quantile {@code q} (0..1): the upper bound of the bucket holding it, capped at the
   * maximum seen, so it is never below the true value and at most 12.5% above.
   */
  public long valueAt(double q) {
    if (q < 0 || q > 1) {
      throw new IllegalArgumentException("quantile must be within 0..1: " + q);
    }
    long total = 0;
    for (long c : counts) {
      total += c;
    }
    if (total == 0) {
      return 0;
    }
    long rank = Math.max(1, (long) Math.ceil(q * total));
    long seen = 0;
    for (int i = 0; i < counts.length; i++) {
      seen += counts[i];
      if (seen >= rank) {
        return Math.min(Histogram.upperBound(i), max);
      }
    }
    return max;
  }

  /**
   * Number of recorded values {@code <= bound}, as Prometheus' {@code le} buckets want it. A fine
   * bucket that straddles the bound is left out (its values may be above it), so the answer can
   * be low by at most one fine bucket - never high.
   */
  public long countAtOrBelow(long bound) {
    long n = 0;
    for (int i = 0; i < counts.length && Histogram.upperBound(i) <= bound; i++) {
      n += counts[i];
    }
    return n;
  }
}
