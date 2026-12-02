package io.turingfix.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ClocksTest {

  @Test
  void manualClockMovesOnlyWhenAsked() {
    ManualClock clock = new ManualClock(1_000);
    assertThat(clock.nanoTime()).isZero();
    clock.advance(5, TimeUnit.MILLISECONDS);
    assertThat(clock.nanoTime()).isEqualTo(5_000_000);
    assertThat(clock.epochNanos()).isEqualTo(5_001_000);
    clock.setEpochNanos(42);
    assertThat(clock.nanoTime()).isEqualTo(5_000_000);
  }

  @Test
  void cachedClockHoldsSnapshotUntilUpdated() {
    ManualClock source = new ManualClock(0);
    CachedClock cached = new CachedClock(source, source);
    source.advance(1, TimeUnit.SECONDS);
    assertThat(cached.nanoTime()).isZero();
    cached.update();
    assertThat(cached.nanoTime()).isEqualTo(1_000_000_000L);
  }

  @Test
  void calibratedClockTracksTheSystemClock() {
    CalibratedEpochClock clock = new CalibratedEpochClock();
    long system = System.currentTimeMillis() * 1_000_000L;
    // generous: CI machines can be slow
    assertThat((double) clock.epochNanos()).isCloseTo(system, within(50_000_000.0));
    clock.calibrate();
    assertThat(Math.abs(clock.lastDriftNanos())).isLessThan(50_000_000L);
  }
}
