package io.turingfix.observability.metrics;

import io.turingfix.core.HotPath;
import java.util.concurrent.atomic.AtomicLong;

/** A value that goes up and down: queue depth, sessions logged on, last sequence number. */
@HotPath
public final class Gauge implements Metric {

  private final String name;
  private final Labels labels;
  private final AtomicLong value = new AtomicLong();

  Gauge(String name, Labels labels) {
    this.name = name;
    this.labels = labels;
  }

  public void set(long v) {
    value.set(v);
  }

  public void add(long delta) {
    value.addAndGet(delta);
  }

  public void inc() {
    value.incrementAndGet();
  }

  public void dec() {
    value.decrementAndGet();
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
    return MetricType.GAUGE;
  }
}
