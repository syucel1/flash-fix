package io.turingfix.tagvalue;

import static io.turingfix.tagvalue.SimpleTokenizer.error;
import static io.turingfix.tagvalue.SimpleTokenizer.parseLength;
import static io.turingfix.tagvalue.Tags.EQUALS;
import static io.turingfix.tagvalue.Tags.SOH;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;

/**
 * Tokenizer that works on 8 bytes at a time ("SIMD within a register").
 *
 * <p>Two tricks do most of the work:
 *
 * <ul>
 *   <li>finding SOH in a word: {@code x = w ^ 0x0101..01}, then the classic has-zero-byte test
 *       {@code (x - 0x0101..01) & ~x & 0x8080..80}; the lowest set bit marks the first SOH.
 *   <li>tags of up to 7 digits are parsed from the same word, by the same method as {@code
 *       AsciiLongs}.
 * </ul>
 *
 * Anything unusual (long tags, bad digits, the last few bytes of a buffer) goes through the same
 * scalar code as {@link SimpleTokenizer}, so both report exactly the same errors.
 */
@HotPath
public final class SwarTokenizer implements Tokenizer {

  private static final long ONES = 0x0101_0101_0101_0101L;
  private static final long HIGHS = 0x8080_8080_8080_8080L;
  private static final long EQUALS_PATTERN = ONES * EQUALS;
  private static final long ZEROS = ONES * '0';

  private final DataFieldTags dataTags;

  public SwarTokenizer(DataFieldTags dataTags) {
    this.dataTags = dataTags;
  }

  @Override
  public int tokenize(Bytes buf, int offset, int length, FieldIndex out) {
    out.reset();
    final int end = offset + length;
    int pendingDataTag = 0;
    int pendingDataLength = 0;
    int i = offset;
    while (i < end) {
      final int tagStart = i;
      int tag = -1;
      int eq = -1;

      if (end - i >= 8) {
        long w = buf.getLongLE(i);
        long x = w ^ EQUALS_PATTERN;
        long m = (x - ONES) & ~x & HIGHS;
        if (m != 0) {
          int k = Long.numberOfTrailingZeros(m) >>> 3; // digits before '='
          if (k > 0 && (w & 0xFF) != '0') {
            long digits = k == 8 ? w : (w << (8 * (8 - k))) | (ZEROS >>> (8 * k));
            if (allDigits(digits)) {
              tag = (int) eightDigits(digits);
              eq = i + k;
            }
          }
        }
      }

      if (tag < 0) {
        // slow path, identical to SimpleTokenizer
        tag = 0;
        byte b;
        while (i < end && (b = buf.getByte(i)) != EQUALS) {
          if (b == SOH) {
            return error(out, Status.MALFORMED_FIELD, tagStart, tag);
          }
          int d = b - '0';
          if (d < 0 || d > 9 || i - tagStart >= 9 || (d == 0 && i == tagStart)) {
            return error(out, Status.INVALID_TAG, i, 0);
          }
          tag = tag * 10 + d;
          i++;
        }
        if (i == end) {
          return error(out, Status.MALFORMED_FIELD, tagStart, tag);
        }
        if (i == tagStart) {
          return error(out, Status.INVALID_TAG, i, 0);
        }
        eq = i;
      }

      int valueStart = eq + 1;
      int valueEnd;
      if (pendingDataTag != 0 && tag == pendingDataTag) {
        valueEnd = valueStart + pendingDataLength;
        if (valueEnd >= end || buf.getByte(valueEnd) != SOH) {
          return error(out, Status.MALFORMED_FIELD, valueStart, tag);
        }
      } else {
        valueEnd = indexOfSoh(buf, valueStart, end);
        if (valueEnd < 0) {
          return error(out, Status.MALFORMED_FIELD, valueStart, tag);
        }
      }
      pendingDataTag = 0;

      int dataTag = dataTags.dataTagFor(tag);
      if (dataTag != 0) {
        int n = parseLength(buf, valueStart, valueEnd - valueStart);
        if (n < 0) {
          return error(out, Status.INVALID_DATA_LENGTH, valueStart, tag);
        }
        pendingDataTag = dataTag;
        pendingDataLength = n;
      }

      if (!out.add(tag, valueStart, valueEnd - valueStart)) {
        return error(out, Status.TOO_MANY_FIELDS, tagStart, tag);
      }
      i = valueEnd + 1;
    }
    return out.count;
  }

  static int indexOfSoh(Bytes buf, int from, int end) {
    int i = from;
    while (end - i >= 8) {
      long x = buf.getLongLE(i) ^ ONES; // SOH is 0x01, so xor with ONES zeroes it
      long m = (x - ONES) & ~x & HIGHS;
      if (m != 0) {
        return i + (Long.numberOfTrailingZeros(m) >>> 3);
      }
      i += 8;
    }
    for (; i < end; i++) {
      if (buf.getByte(i) == SOH) {
        return i;
      }
    }
    return -1;
  }

  private static boolean allDigits(long chunk) {
    return ((chunk & 0xF0F0_F0F0_F0F0_F0F0L)
            | (((chunk + 0x0606_0606_0606_0606L) & 0xF0F0_F0F0_F0F0_F0F0L) >>> 4))
        == 0x3333_3333_3333_3333L;
  }

  private static long eightDigits(long chunk) {
    long v = chunk - ZEROS;
    v = (v * 10 + (v >>> 8)) & 0x00FF_00FF_00FF_00FFL;
    v = (v * 100 + (v >>> 16)) & 0x0000_FFFF_0000_FFFFL;
    return (v * 10_000 + (v >>> 32)) & 0xFFFF_FFFFL;
  }
}
