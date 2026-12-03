package io.flashfix.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FlashFixTest {

  @Test
  void versionIsNeverNull() {
    assertThat(FlashFix.version()).isNotBlank();
  }
}
