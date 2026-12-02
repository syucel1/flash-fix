package io.turingfix.core.time;

/**
 * Snapshot of both clocks, refreshed once per event-loop iteration with {@link #update()}. Session
 * code reads the snapshot, so a batch of messages shares one clock read.
 */
public final class CachedClock implements NanoClock, EpochClock {

  private final NanoClock nanoSource;
  private final EpochClock epochSource;
  private long nanos;
  private long epochNanos;

  public CachedClock(NanoClock nanoSource, EpochClock epochSource) {
    this.nanoSource = nanoSource;
    this.epochSource = epochSource;
    update();
  }

  public void update() {
    nanos = nanoSource.nanoTime();
    epochNanos = epochSource.epochNanos();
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
