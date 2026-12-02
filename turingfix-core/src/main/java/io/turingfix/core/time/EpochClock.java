package io.turingfix.core.time;

/** Wall-clock time as nanoseconds since 1970-01-01T00:00Z. Used for SendingTime and schedules. */
@FunctionalInterface
public interface EpochClock {
  long epochNanos();
}
