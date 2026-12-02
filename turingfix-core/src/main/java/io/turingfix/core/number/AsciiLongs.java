package io.turingfix.core.number;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.text.AsciiNumbers;

/**
 * Parsing and formatting of decimal integers straight from/to ASCII bytes.
 *
 * <p>Parsing uses SWAR (eight digits per step, see Lemire's "Faster integer parsing") whenever
 * eight bytes are available, which is the common case for sequence numbers and quantities.
 */
@HotPath
public final class AsciiLongs {

  /** Returned by the parse methods for malformed or out-of-range input. */
  public static final long INVALID = Long.MIN_VALUE;

  private static final long ZEROS = 0x3030_3030_3030_3030L;

  // "00" "01" ... "99" as pairs of bytes
  private static final byte[] PAIRS = new byte[200];

  static {
    for (int i = 0; i < 100; i++) {
      PAIRS[i * 2] = (byte) ('0' + i / 10);
      PAIRS[i * 2 + 1] = (byte) ('0' + i % 10);
    }
  }

  private AsciiLongs() {}

  /**
   * Parses an optionally signed decimal. No spaces, no '+', at most 18 digits (FIX ints never need
   * more). Returns {@link #INVALID} for anything else, including empty input.
   */
  public static long parse(Bytes bytes, int offset, int length) {
    if (length <= 0) {
      return INVALID;
    }
    boolean negative = false;
    if (bytes.getByte(offset) == '-') {
      negative = true;
      offset++;
      length--;
      if (length == 0) {
        return INVALID;
      }
    }
    if (length > 18) {
      return INVALID;
    }
    long value = parseDigits(bytes, offset, length);
    if (value < 0) {
      return INVALID;
    }
    return negative ? -value : value;
  }

  /** Parses 1..18 digits; returns -1 if a non-digit is found. */
  static long parseDigits(Bytes bytes, int offset, int length) {
    long value = 0;
    int i = offset;
    int end = offset + length;
    while (end - i >= 8) {
      long chunk = bytes.getLongLE(i);
      if (!allDigits(chunk)) {
        return -1;
      }
      value = value * 100_000_000L + eightDigits(chunk);
      i += 8;
    }
    for (; i < end; i++) {
      int d = bytes.getByte(i) - '0';
      if (d < 0 || d > 9) {
        return -1;
      }
      value = value * 10 + d;
    }
    return value;
  }

  static boolean allDigits(long chunk) {
    return (((chunk & 0xF0F0_F0F0_F0F0_F0F0L)
                | (((chunk + 0x0606_0606_0606_0606L) & 0xF0F0_F0F0_F0F0_F0F0L) >>> 4))
            == 0x3333_3333_3333_3333L);
  }

  /** Eight ASCII digits loaded little-endian (first digit in the lowest byte). */
  static long eightDigits(long chunk) {
    long v = chunk - ZEROS;
    v = (v * 10 + (v >>> 8)) & 0x00FF_00FF_00FF_00FFL;
    v = (v * 100 + (v >>> 16)) & 0x0000_FFFF_0000_FFFFL;
    return (v * 10_000 + (v >>> 32)) & 0xFFFF_FFFFL;
  }

  /** Writes {@code value} at {@code index}; returns the number of bytes written. */
  public static int put(Bytes bytes, int index, long value) {
    if (value < 0) {
      if (value == Long.MIN_VALUE) {
        // not reachable from FIX, but don't loop forever on it
        throw new IllegalArgumentException("Long.MIN_VALUE");
      }
      bytes.putByte(index, (byte) '-');
      return 1 + putPositive(bytes, index + 1, -value);
    }
    return putPositive(bytes, index, value);
  }

  /** Writes a non-negative value. */
  public static int putPositive(Bytes bytes, int index, long value) {
    int digits = AsciiNumbers.digitCount(value);
    putDigits(bytes, index, value, digits);
    return digits;
  }

  /** Writes exactly {@code width} digits, left-padding with zeros. Value must fit. */
  public static void putPadded(Bytes bytes, int index, long value, int width) {
    putDigits(bytes, index, value, width);
  }

  private static void putDigits(Bytes bytes, int index, long value, int width) {
    int pos = index + width;
    while (value >= 100) {
      int pair = (int) (value % 100) * 2;
      value /= 100;
      bytes.putByte(--pos, PAIRS[pair + 1]);
      bytes.putByte(--pos, PAIRS[pair]);
    }
    if (value >= 10) {
      int pair = (int) value * 2;
      bytes.putByte(--pos, PAIRS[pair + 1]);
      bytes.putByte(--pos, PAIRS[pair]);
    } else {
      bytes.putByte(--pos, (byte) ('0' + value));
    }
    while (pos > index) {
      bytes.putByte(--pos, (byte) '0');
    }
  }
}
