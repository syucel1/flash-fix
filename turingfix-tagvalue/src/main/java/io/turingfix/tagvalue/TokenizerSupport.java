package io.turingfix.tagvalue;

import static io.turingfix.tagvalue.Tags.EQUALS;
import static io.turingfix.tagvalue.Tags.SOH;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;

/**
 * Pieces both tokenizers share, so they can't drift apart on the error cases. Package-private on
 * purpose.
 */
@HotPath
final class TokenizerSupport {

  /** Tags are positive ints; nine digits keeps them clear of overflow. */
  static final int MAX_TAG_DIGITS = 9;

  private TokenizerSupport() {}

  /**
   * Parses the tag starting at {@code from} byte by byte. Returns the tag and the position of its
   * '=' packed as {@code (long) equalsAt << 32 | tag}, or a negative status (already recorded in
   * {@code out}).
   */
  static long scanTag(Bytes buf, int from, int end, FieldIndex out) {
    int i = from;
    int tag = 0;
    byte b;
    while (i < end && (b = buf.getByte(i)) != EQUALS) {
      if (b == SOH) {
        return error(out, Status.MALFORMED_FIELD, from, tag); // "55<SOH>": no '='
      }
      int d = b - '0';
      if (d < 0 || d > 9 || i - from >= MAX_TAG_DIGITS || (d == 0 && i == from)) {
        return error(out, Status.INVALID_TAG, i, 0);
      }
      tag = tag * 10 + d;
      i++;
    }
    if (i == end) {
      return error(out, Status.MALFORMED_FIELD, from, tag);
    }
    if (i == from) {
      return error(out, Status.INVALID_TAG, i, 0);
    }
    return (long) i << 32 | tag;
  }

  static int tagOf(long scanned) {
    return (int) scanned;
  }

  static int equalsAt(long scanned) {
    return (int) (scanned >>> 32);
  }

  /** Value of a Length field (before a data field), or -1 if it isn't 1-9 plain digits. */
  static int parseLength(Bytes buf, int offset, int length) {
    if (length == 0 || length > 9) {
      return -1;
    }
    int v = 0;
    for (int i = 0; i < length; i++) {
      int d = buf.getByte(offset + i) - '0';
      if (d < 0 || d > 9) {
        return -1;
      }
      v = v * 10 + d;
    }
    return v;
  }

  static int error(FieldIndex out, int status, int offset, int tag) {
    out.errorOffset = offset;
    out.errorTag = tag;
    return status;
  }
}
