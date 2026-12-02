package io.turingfix.core.time;

import java.time.Clock;
import java.time.Instant;

/**
 * Epoch nanoseconds derived from {@link System#nanoTime()} plus an offset measured against the
 * system clock.
 *
 * <p>Reading it is one nanoTime call and an add, no allocation. The offset is re-measured by
 * {@link #calibrate()}, which allocates an {@link Instant} and therefore belongs on the service
 * thread, roughly once a second. NTP slewing makes the two clocks drift apart slowly; the drift is
 * exposed so it can be graphed.
 */
public final class CalibratedEpochClock implements EpochClock {

  private final Clock wall;
  private volatile long offsetNanos;
  private volatile long lastDriftNanos;

  public CalibratedEpochClock() {
    this(Clock.systemUTC());
  }

  CalibratedEpochClock(Clock wall) {
    this.wall = wall;
    this.offsetNanos = measureOffset();
  }

  @Override
  public long epochNanos() {
    return System.nanoTime() + offsetNanos;
  }

  /** Re-reads the wall clock. Returns the drift (new offset minus old) in nanoseconds. */
  public long calibrate() {
    long fresh = measureOffset();
    long drift = fresh - offsetNanos;
    offsetNanos = fresh;
    lastDriftNanos = drift;
    return drift;
  }

  public long lastDriftNanos() {
    return lastDriftNanos;
  }

  private long measureOffset() {
    // take the tightest of a few samples so a preemption between the two reads doesn't skew it
    long best = Long.MAX_VALUE;
    long offset = 0;
    for (int i = 0; i < 5; i++) {
      long before = System.nanoTime();
      Instant now = wall.instant();
      long after = System.nanoTime();
      long window = after - before;
      if (window < best) {
        best = window;
        long epoch = now.getEpochSecond() * 1_000_000_000L + now.getNano();
        offset = epoch - (before + window / 2);
      }
    }
    return offset;
  }
}
