package io.turingfix.core.time;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;

/**
 * Parses FIX UTCTimestamp values ({@code YYYYMMDD-HH:MM:SS[.sss[sss[sss[sss]]]]}) into epoch
 * nanoseconds. Picosecond values are accepted and truncated, as FIX allows them on the wire.
 *
 * <p>Leap seconds ({@code :60}) are accepted and folded into the next second, like everyone else
 * does.
 */
@HotPath
public final class UtcTimestamps {

  public static final long INVALID = Long.MIN_VALUE;

  private UtcTimestamps() {}

  public static long parse(Bytes b, int offset, int length) {
    if (length != 17 && length != 21 && length != 24 && length != 27 && length != 30) {
      return INVALID;
    }
    int year = digits(b, offset, 4);
    int month = digits(b, offset + 4, 2);
    int day = digits(b, offset + 6, 2);
    int hour = digits(b, offset + 9, 2);
    int minute = digits(b, offset + 12, 2);
    int second = digits(b, offset + 15, 2);
    if ((year | month | day | hour | minute | second) < 0
        || b.getByte(offset + 8) != '-'
        || b.getByte(offset + 11) != ':'
        || b.getByte(offset + 14) != ':') {
      return INVALID;
    }
    if (!CivilTime.isValidDate(year, month, day) || hour > 23 || minute > 59 || second > 60) {
      return INVALID;
    }
    long nanoOfSecond = 0;
    if (length > 17) {
      if (b.getByte(offset + 17) != '.') {
        return INVALID;
      }
      int fractionDigits = Math.min(length - 18, 9);
      int f = digits(b, offset + 18, fractionDigits);
      if (f < 0) {
        return INVALID;
      }
      if (length == 30 && digits(b, offset + 27, 3) < 0) {
        return INVALID; // picoseconds must still be digits even though we drop them
      }
      nanoOfSecond = f * POW10[9 - fractionDigits];
    }
    long days = CivilTime.daysFromCivil(year, month, day);
    long seconds = days * 86_400L + hour * 3600L + minute * 60L + second;
    return seconds * 1_000_000_000L + nanoOfSecond;
  }

  private static final long[] POW10 = {
    1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000, 1_000_000_000
  };

  /** Up to 9 digits as an int, or -1. */
  private static int digits(Bytes b, int offset, int count) {
    int v = 0;
    for (int i = 0; i < count; i++) {
      int d = b.getByte(offset + i) - '0';
      if (d < 0 || d > 9) {
        return -1;
      }
      v = v * 10 + d;
    }
    return v;
  }
}
