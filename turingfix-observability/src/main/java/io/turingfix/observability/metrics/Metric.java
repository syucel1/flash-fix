package io.turingfix.observability.metrics;

/** One time series: a name, its labels, and a way to read the current value. */
public sealed interface Metric permits Counter, Gauge, FunctionCounter, FunctionGauge, Histogram {

  String name();

  Labels labels();

  MetricType type();
}
