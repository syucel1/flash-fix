package io.turingfix.core.time;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;

/**
 * Writes UTCTimestamps. Every outbound message carries at least one, so this is worth caching: the
 * {@code YYYYMMDD-HH:MM:SS} part is kept as bytes and only re-rendered when the second changes
 * (and the date part only when the day changes), leaving just the fraction to format.
 *
 * <p>One instance per thread; not thread safe.
 */
@HotPath
public final class TimestampFormatter {

  private static final int DATE_TIME_LEN = 17;

  private final byte[] prefix = new byte[DATE_TIME_LEN];
  private final Bytes prefixBytes = Bytes.wrap(prefix);
  private long cachedSecond = Long.MIN_VALUE;
  private long cachedDayStart = Long.MIN_VALUE;

  public TimestampFormatter() {
    prefix[8] = '-';
    prefix[11] = ':';
    prefix[14] = ':';
  }

  /** Writes the timestamp at {@code index}; returns bytes written. */
  public int format(Bytes out, int index, long epochNanos, TimestampPrecision precision) {
    long second = Math.floorDiv(epochNanos, 1_000_000_000L);
    int nanoOfSecond = (int) Math.floorMod(epochNanos, 1_000_000_000L);

    if (second != cachedSecond) {
      if (second < cachedDayStart || second >= cachedDayStart + 86_400) {
        renderDate(Math.floorDiv(second, 86_400L));
        cachedDayStart = second;
      }
      renderTime((int) Math.floorMod(second, 86_400L));
      cachedSecond = second;
    }

    out.putBytes(index, prefix, 0, DATE_TIME_LEN);
    int digits = precision.digits();
    if (digits == 0) {
      return DATE_TIME_LEN;
    }
    out.putByte(index + DATE_TIME_LEN, (byte) '.');
    long fraction =
        switch (precision) {
          case MILLIS -> nanoOfSecond / 1_000_000;
          case MICROS -> nanoOfSecond / 1_000;
          default -> nanoOfSecond;
        };
    AsciiLongs.putPadded(out, index + DATE_TIME_LEN + 1, fraction, digits);
    return DATE_TIME_LEN + 1 + digits;
  }

  private void renderDate(long epochDay) {
    int ymd = CivilTime.civilFromDays(epochDay);
    AsciiLongs.putPadded(prefixBytes, 0, ymd, 8);
  }

  private void renderTime(int secondOfDay) {
    AsciiLongs.putPadded(prefixBytes, 9, secondOfDay / 3600, 2);
    AsciiLongs.putPadded(prefixBytes, 12, (secondOfDay / 60) % 60, 2);
    AsciiLongs.putPadded(prefixBytes, 15, secondOfDay % 60, 2);
  }
}
