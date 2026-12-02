package io.turingfix.core.time;

import java.util.concurrent.TimeUnit;

/** A clock that only moves when told to. For tests and simulations. */
public final class ManualClock implements NanoClock, EpochClock {

  private long nanos;
  private long epochNanos;

  public ManualClock(long epochNanos) {
    this.epochNanos = epochNanos;
  }

  public ManualClock advance(long amount, TimeUnit unit) {
    long n = unit.toNanos(amount);
    nanos += n;
    epochNanos += n;
    return this;
  }

  /** Jumps the wall clock only (an NTP step); monotonic time is unaffected. */
  public ManualClock setEpochNanos(long epochNanos) {
    this.epochNanos = epochNanos;
    return this;
  }

  @Override
  public long nanoTime() {
    return nanos;
  }

  @Override
  public long epochNanos() {
    return epochNanos;
  }
}
