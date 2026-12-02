package io.turingfix.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StatusTest {

  @Test
  void errorsAreNegativeAndCarryCategory() {
    assertThat(Status.isError(Status.BACKPRESSURE)).isTrue();
    assertThat(Status.category(Status.BACKPRESSURE)).isEqualTo(Status.CAT_CAPACITY);
    assertThat(Status.category(Status.INVALID_DECIMAL)).isEqualTo(Status.CAT_PARSE);
    assertThat(Status.isError(5)).isFalse();
    assertThat(Status.describe(Status.NOT_LOGGED_ON)).isEqualTo("NOT_LOGGED_ON");
    assertThat(Status.describe(12)).isEqualTo("OK");
  }
}
