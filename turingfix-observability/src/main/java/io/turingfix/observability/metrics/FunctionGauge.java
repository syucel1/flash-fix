package io.turingfix.observability.metrics;

import java.util.function.DoubleSupplier;

/** A gauge computed on each scrape, e.g. heap used or ring fill ratio. */
public final class FunctionGauge implements Metric {

  private final String name;
  private final Labels labels;
  private final DoubleSupplier source;

  FunctionGauge(String name, Labels labels, DoubleSupplier source) {
    this.name = name;
    this.labels = labels;
    this.source = source;
  }

  public double get() {
    return source.getAsDouble();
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
