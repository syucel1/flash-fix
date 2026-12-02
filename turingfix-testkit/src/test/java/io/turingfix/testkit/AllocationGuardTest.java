package io.turingfix.testkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AllocationGuardTest {

  private long counter;
  private Object sink;

  @Test
  void passesWhenNothingIsAllocated() {
    AllocationGuard.assertNoAllocation(() -> counter += 3);
    assertThat(counter).isPositive();
  }

  @Test
  void failsWhenTheActionAllocates() {
    assertThatThrownBy(() -> AllocationGuard.assertNoAllocation(() -> sink = new long[16]))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("bytes were allocated");
  }

  @Test
  void measureReportsRoughSize() {
    long bytes = AllocationGuard.measure(() -> sink = new byte[1024]);
    assertThat(bytes).isGreaterThanOrEqualTo(1024);
  }
}
