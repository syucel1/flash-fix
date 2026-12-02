package io.turingfix.observability.metrics;

import io.turingfix.core.HotPath;
import java.util.concurrent.atomic.AtomicLong;

/** A monotonically increasing count. Thread-safe; {@link #inc()} is one atomic add. */
@HotPath
public final class Counter implements Metric {

  private final String name;
  private final Labels labels;
  private final AtomicLong value = new AtomicLong();

  Counter(String name, Labels labels) {
    this.name = name;
    this.labels = labels;
  }

  public void inc() {
    value.incrementAndGet();
  }

  /** Adds {@code n}; negative amounts are ignored, counters only go up. */
  public void add(long n) {
    if (n > 0) {
      value.addAndGet(n);
    }
  }

  public long get() {
    return value.get();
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
    return MetricType.COUNTER;
  }
}
