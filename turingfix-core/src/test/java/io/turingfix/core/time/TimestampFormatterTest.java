package io.turingfix.core.time;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import io.turingfix.testkit.Requirement;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;

@Requirement("FR-COD-09")
class TimestampFormatterTest {

  private static final DateTimeFormatter NANOS =
      DateTimeFormatter.ofPattern("yyyyMMdd-HH:mm:ss.SSSSSSSSS").withZone(ZoneOffset.UTC);

  private final TimestampFormatter formatter = new TimestampFormatter();
  private final Bytes out = Bytes.allocate(64);

  private String format(long epochNanos, TimestampPrecision precision) {
    int n = formatter.format(out, 0, epochNanos, precision);
    assertThat(n).isEqualTo(precision.length());
    return new String(out.toByteArray(0, n), StandardCharsets.US_ASCII);
  }

  private static long nanos(String iso) {
    Instant i = Instant.parse(iso);
    return i.getEpochSecond() * 1_000_000_000L + i.getNano();
  }

  @Test
  void allPrecisions() {
    long t = nanos("2026-12-01T22:31:00.123456789Z");
    assertThat(format(t, TimestampPrecision.SECONDS)).isEqualTo("20261201-22:31:00");
    assertThat(format(t, TimestampPrecision.MILLIS)).isEqualTo("20261201-22:31:00.123");
    assertThat(format(t, TimestampPrecision.MICROS)).isEqualTo("20261201-22:31:00.123456");
    assertThat(format(t, TimestampPrecision.NANOS)).isEqualTo("20261201-22:31:00.123456789");
  }

  @Test
  void padsSmallFractions() {
    assertThat(format(nanos("2026-01-02T03:04:05.000007Z"), TimestampPrecision.MICROS))
        .isEqualTo("20260102-03:04:05.000007");
  }

  @Test
  void keepsUpAsTimeMovesOn() {
    long t = nanos("2026-06-30T09:15:59.999Z");
    assertThat(format(t, TimestampPrecision.MILLIS)).isEqualTo("20260630-09:15:59.999");
    assertThat(format(t + 1_000_000, TimestampPrecision.MILLIS))
        .isEqualTo("20260630-09:16:00.000");
    assertThat(format(t + 3_600_000_000_000L, TimestampPrecision.MILLIS))
        .isEqualTo("20260630-10:15:59.999");
    // going backwards (NTP step) must also work
    assertThat(format(t - 60_000_000_000L, TimestampPrecision.MILLIS))
        .isEqualTo("20260630-09:14:59.999");
  }

  @Test
  void leapDay() {
    assertThat(format(nanos("2028-02-29T12:00:00Z"), TimestampPrecision.SECONDS))
        .isEqualTo("20280229-12:00:00");
  }

  @Test
  @Requirement("NFR-DET-01")
  void doesNotAllocate() {
    long[] t = {nanos("2026-12-01T22:31:00Z")};
    AllocationGuard.assertNoAllocation(
        () -> formatter.format(out, 0, t[0] += 1_234_567, TimestampPrecision.MICROS));
  }

  @Property
  void matchesJavaTime(@ForAll @LongRange(min = 0, max = 4_102_444_799_999_999_999L) long t) {
    String expected = NANOS.format(Instant.ofEpochSecond(0, t));
    assertThat(new TimestampFormatterTest().format(t, TimestampPrecision.NANOS))
        .isEqualTo(expected);
  }
}
