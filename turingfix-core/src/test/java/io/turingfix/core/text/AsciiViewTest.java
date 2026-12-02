package io.turingfix.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class AsciiViewTest {

  private static Bytes ascii(String s) {
    return Bytes.wrap(s.getBytes(StandardCharsets.US_ASCII));
  }

  @Test
  void behavesLikeAString() {
    AsciiView view = new AsciiView(ascii("xx55=VOD.L|"), 5, 5);
    assertThat(view.length()).isEqualTo(5);
    assertThat(view.charAt(3)).isEqualTo('.');
    assertThat(view.toString()).isEqualTo("VOD.L");
    assertThat(view.hashCode()).isEqualTo("VOD.L".hashCode());
    assertThat(view.subSequence(0, 3).toString()).isEqualTo("VOD");
    assertThat(view.compareTo("VOD.M")).isNegative();
  }

  @Test
  void contentEqualsWithoutAllocating() {
    AsciiView view = new AsciiView(ascii("ORDER-1"), 0, 7);
    byte[] expected = "ORDER-1".getBytes(StandardCharsets.US_ASCII);
    assertThat(view.contentEquals("ORDER-1")).isTrue();
    assertThat(view.contentEquals("ORDER-2")).isFalse();
    assertThat(view.contentEquals("ORDER")).isFalse();
    AllocationGuard.assertNoAllocation(() -> view.contentEquals(expected));
  }

  @Test
  void canBeRepointed() {
    Bytes b = ascii("ABCDEF");
    AsciiView view = new AsciiView();
    assertThat(view.wrap(b, 0, 2).toString()).isEqualTo("AB");
    assertThat(view.wrap(b, 4, 2).toString()).isEqualTo("EF");
  }
}
