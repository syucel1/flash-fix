package io.turingfix.core.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MutableAsciiBufferTest {

  @Test
  void appendsTextAndNumbers() {
    MutableAsciiBuffer buf = new MutableAsciiBuffer(32);
    buf.append("CLORD-").append(42).append('-').append(-7L);
    assertThat(buf.toString()).isEqualTo("CLORD-42--7");
    assertThat(buf.contentEquals("CLORD-42--7")).isTrue();
  }

  @Test
  void handlesExtremes() {
    MutableAsciiBuffer buf = new MutableAsciiBuffer(32);
    assertThat(buf.append(Long.MIN_VALUE).toString()).isEqualTo(String.valueOf(Long.MIN_VALUE));
    assertThat(buf.clear().append(0).toString()).isEqualTo("0");
    assertThat(buf.clear().append(Long.MAX_VALUE).toString())
        .isEqualTo(String.valueOf(Long.MAX_VALUE));
  }

  @Test
  void refusesToTruncate() {
    MutableAsciiBuffer buf = new MutableAsciiBuffer(4);
    assertThatThrownBy(() -> buf.set("TOO-LONG")).isInstanceOf(IllegalArgumentException.class);
  }
}
