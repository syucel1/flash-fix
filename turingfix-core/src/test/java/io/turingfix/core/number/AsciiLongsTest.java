package io.turingfix.core.number;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import java.nio.charset.StandardCharsets;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AsciiLongsTest {

  private static Bytes ascii(String s) {
    return Bytes.wrap(s.getBytes(StandardCharsets.US_ASCII));
  }

  @ParameterizedTest
  @CsvSource({
    "0, 0",
    "7, 7",
    "-7, -7",
    "12345678, 12345678",
    "123456789, 123456789",
    "00001201, 1201",
    "999999999999999999, 999999999999999999",
    "-100000000000000000, -100000000000000000",
  })
  void parses(String text, long expected) {
    assertThat(AsciiLongs.parse(ascii(text), 0, text.length())).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "-", "12a45678", "1234567X9", "1234567890123456789", "+5", "1 2"})
  void rejects(String text) {
    assertThat(AsciiLongs.parse(ascii(text), 0, text.length())).isEqualTo(AsciiLongs.INVALID);
  }

  @Test
  void swarDigitCheckSpotsEveryPosition() {
    for (int i = 0; i < 8; i++) {
      byte[] raw = "11111111".getBytes(StandardCharsets.US_ASCII);
      raw[i] = ':'; // one past '9'
      assertThat(AsciiLongs.allDigits(Bytes.wrap(raw).getLongLE(0))).as("pos %d", i).isFalse();
      raw[i] = '/'; // one before '0'
      assertThat(AsciiLongs.allDigits(Bytes.wrap(raw).getLongLE(0))).as("pos %d", i).isFalse();
    }
  }

  @Test
  void writesPaddedAndUnpadded() {
    Bytes out = Bytes.allocate(32);
    int n = AsciiLongs.put(out, 0, -1201);
    assertThat(new String(out.toByteArray(0, n), StandardCharsets.US_ASCII)).isEqualTo("-1201");
    AsciiLongs.putPadded(out, 0, 7, 3);
    assertThat(new String(out.toByteArray(0, 3), StandardCharsets.US_ASCII)).isEqualTo("007");
  }

  @Test
  void noAllocation() {
    Bytes in = ascii("8=FIX.4.4\u00019=123456789\u0001");
    Bytes out = Bytes.allocateDirect(32);
    AllocationGuard.assertNoAllocation(
        () -> AsciiLongs.put(out, 0, AsciiLongs.parse(in, 12, 9)));
  }

  @Property
  void roundTrip(@ForAll @LongRange(min = -999_999_999_999_999_999L, max = 999_999_999_999_999_999L) long value) {
    Bytes out = Bytes.allocate(32);
    int n = AsciiLongs.put(out, 0, value);
    assertThat(AsciiLongs.parse(out, 0, n)).isEqualTo(value);
  }
}
