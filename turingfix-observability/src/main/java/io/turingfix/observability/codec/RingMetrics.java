package io.turingfix.observability.codec;

import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.ring.OneToOneRing;
import io.turingfix.observability.metrics.MetricRegistry;

/** Fill level of the engine's rings, read on each scrape. A ring that stays full is a slow consumer. */
public final class RingMetrics {

  private RingMetrics() {}

  public static void register(MetricRegistry registry, String ring, OneToOneRing r) {
    registry.gauge("ring_used_bytes", "Bytes waiting in a ring", r::size, "ring", ring);
    registry.gauge("ring_capacity_bytes", "Ring capacity", r::capacity, "ring", ring);
  }

  public static void register(MetricRegistry registry, String ring, ManyToOneRing r) {
    registry.gauge("ring_used_bytes", "Bytes waiting in a ring", r::size, "ring", ring);
    registry.gauge("ring_capacity_bytes", "Ring capacity", r::capacity, "ring", ring);
  }
}
