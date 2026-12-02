package io.turingfix.observability.metrics;

import java.util.function.LongSupplier;

/** A counter read from somewhere else on each scrape (a JMX bean, a ring's drop count). */
public final class FunctionCounter implements Metric {

  private final String name;
  private final Labels labels;
  private final LongSupplier source;

  FunctionCounter(String name, Labels labels, LongSupplier source) {
    this.name = name;
    this.labels = labels;
    this.source = source;
  }

  public long get() {
    return source.getAsLong();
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
