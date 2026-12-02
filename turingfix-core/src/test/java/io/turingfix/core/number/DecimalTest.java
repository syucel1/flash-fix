package io.turingfix.core.number;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import io.turingfix.testkit.Requirement;
import java.nio.charset.StandardCharsets;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@Requirement("FR-COD-08")
class DecimalTest {

  private final Decimal d = new Decimal();

  @ParameterizedTest
  @CsvSource({
    "1.50, 150, 2",
    "-12.5, -125, 1",
    "0, 0, 0",
    "007.25, 725, 2",
    ".5, 5, 1",
    "100, 100, 0",
    "123456789012.345678, 123456789012345678, 6",
  })
  void parsesFixFloats(String text, long mantissa, int scale) {
    assertThat(d.parse(text)).isEqualTo(Status.OK);
    assertThat(d.mantissa()).isEqualTo(mantissa);
    assertThat(d.scale()).isEqualTo(scale);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "-", ".", "1.2.3", "abc", "1e5", "+1", "1234567890123456789", " 1"})
  void rejectsGarbage(String text) {
    d.set(42, 0);
    assertThat(d.parse(text)).isEqualTo(Status.INVALID_DECIMAL);
    assertThat(d.mantissa()).isEqualTo(42);
  }

  @ParameterizedTest
  @CsvSource({
    "150, 2, 1.50",
    "5, 2, 0.05",
    "25, 2, 0.25",
    "105, 2, 1.05",
    "-125, 1, -12.5",
    "-307, 2, -3.07",
    "0, 3, 0.000",
    "42, 0, 42",
    "-42, 0, -42",
  })
  void formatsWithExactScale(long mantissa, int scale, String expected) {
    assertThat(format(d.set(mantissa, scale))).isEqualTo(expected);
    assertThat(d.formattedLength()).isEqualTo(expected.length());
  }

  @Test
  void comparesNumericallyAcrossScales() {
    Decimal a = new Decimal(15, 1);
    Decimal b = new Decimal(150, 2);
    assertThat(a.compareTo(b)).isZero();
    assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
    assertThat(new Decimal(-1, 0).compareTo(new Decimal(1, 3))).isNegative();
    assertThat(new Decimal(Long.MAX_VALUE / 10, 0).compareTo(new Decimal(1, 18))).isPositive();
  }

  @Test
  @Requirement("NFR-DET-01")
  void parseAndFormatDoNotAllocate() {
    Bytes in = Bytes.wrap("44=1234.5678\u0001".getBytes(StandardCharsets.US_ASCII));
    Bytes out = Bytes.allocateDirect(32);
    AllocationGuard.assertNoAllocation(
        () -> {
          d.parse(in, 3, 9);
          d.format(out, 0);
        });
  }

  @Property
  void formatThenParseRoundTrips(
      @ForAll @LongRange(min = 0, max = 999_999_999_999_999_999L) long mantissa,
      @ForAll @IntRange(min = 0, max = 18) int scale) {
    Decimal original = new Decimal(mantissa, scale);
    Decimal parsed = new Decimal();
    assertThat(parsed.parse(format(original))).isEqualTo(Status.OK);
    assertThat(parsed.mantissa()).isEqualTo(mantissa);
    assertThat(parsed.scale()).isEqualTo(scale);
  }

  private static String format(Decimal value) {
    Bytes out = Bytes.allocate(64);
    int n = value.format(out, 0);
    return new String(out.toByteArray(0, n), StandardCharsets.US_ASCII);
  }
}
