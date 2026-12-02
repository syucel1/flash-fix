package io.turingfix.observability.metrics;

/** The Prometheus metric types we produce. */
public enum MetricType {
  COUNTER("counter"),
  GAUGE("gauge"),
  HISTOGRAM("histogram");

  private final String exposition;

  MetricType(String exposition) {
    this.exposition = exposition;
  }

  /** The word used on the {@code # TYPE} line. */
  public String exposition() {
    return exposition;
  }
}
