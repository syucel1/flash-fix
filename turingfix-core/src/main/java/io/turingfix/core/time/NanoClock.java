package io.turingfix.core.time;

/** Monotonic nanoseconds, for durations and timers. Not related to wall time. */
@FunctionalInterface
public interface NanoClock {
  long nanoTime();
}
