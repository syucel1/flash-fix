package io.turingfix.core.collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class IntArrayListTest {

  @Test
  void addGetGrow() {
    IntArrayList list = new IntArrayList(2);
    for (int i = 0; i < 10; i++) {
      list.add(i * i);
    }
    assertThat(list.size()).isEqualTo(10);
    assertThat(list.get(9)).isEqualTo(81);
    assertThat(list.contains(49)).isTrue();
    assertThat(list.removeLast()).isEqualTo(81);
    assertThat(list.toArray()).hasSize(9);
    assertThatThrownBy(() -> list.get(9)).isInstanceOf(IndexOutOfBoundsException.class);
  }
}
