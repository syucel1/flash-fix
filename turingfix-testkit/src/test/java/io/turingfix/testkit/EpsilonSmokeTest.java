package io.turingfix.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Sanity check that the epsilonTest task really runs on the no-op collector. */
@Tag("epsilon")
class EpsilonSmokeTest {

  @Test
  void runsUnderEpsilon() {
    assertThat(ManagementFactory.getRuntimeMXBean().getInputArguments())
        .contains("-XX:+UseEpsilonGC");
  }
}
