package io.turingfix.observability.prometheus;

/** A named yes/no check for the /health and /ready endpoints, e.g. "all sessions logged on". */
@FunctionalInterface
public interface HealthCheck {

  /** Null or empty when healthy, otherwise a short reason. */
  String problem();
}
