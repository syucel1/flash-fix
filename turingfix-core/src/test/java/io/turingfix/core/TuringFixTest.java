package io.turingfix.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TuringFixTest {

  @Test
  void versionIsNeverNull() {
    assertThat(TuringFix.version()).isNotBlank();
  }
}
