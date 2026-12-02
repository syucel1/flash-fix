package io.turingfix.tagvalue;

import static io.turingfix.tagvalue.Tags.EQUALS;
import static io.turingfix.tagvalue.Tags.SOH;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;

/**
 * Byte-at-a-time tokenizer. Easy to read, easy to trust - it is the reference the fast one is
 * tested against, and the fallback.
 */
@HotPath
public final class SimpleTokenizer implements Tokenizer {

  private static final int MAX_TAG_DIGITS = 9;

  private final DataFieldTags dataTags;

  public SimpleTokenizer(DataFieldTags dataTags) {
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
      // tag
      int tagStart = i;
      int tag = 0;
      byte b;
      while (i < end && (b = buf.getByte(i)) != EQUALS) {
        if (b == SOH) {
          return error(out, Status.MALFORMED_FIELD, tagStart, tag); // "55<SOH>": no '='
        }
        int d = b - '0';
        if (d < 0 || d > 9 || i - tagStart >= MAX_TAG_DIGITS || (d == 0 && i == tagStart)) {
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
      i++; // '='

      // value
      int valueStart = i;
      int valueEnd;
      if (pendingDataTag != 0 && tag == pendingDataTag) {
        valueEnd = valueStart + pendingDataLength;
        if (valueEnd >= end || buf.getByte(valueEnd) != SOH) {
          return error(out, Status.MALFORMED_FIELD, valueStart, tag);
        }
      } else {
        valueEnd = valueStart;
        while (valueEnd < end && buf.getByte(valueEnd) != SOH) {
          valueEnd++;
        }
        if (valueEnd == end) {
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
