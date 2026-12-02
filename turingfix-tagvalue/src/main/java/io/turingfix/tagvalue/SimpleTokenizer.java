package io.turingfix.tagvalue;

import static io.turingfix.tagvalue.Tags.SOH;
import static io.turingfix.tagvalue.TokenizerSupport.equalsAt;
import static io.turingfix.tagvalue.TokenizerSupport.error;
import static io.turingfix.tagvalue.TokenizerSupport.parseLength;
import static io.turingfix.tagvalue.TokenizerSupport.scanTag;
import static io.turingfix.tagvalue.TokenizerSupport.tagOf;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;

/**
 * Byte-at-a-time tokenizer. Easy to read, easy to trust - it is the reference the fast one is
 * tested against, and the fallback.
 */
@HotPath
public final class SimpleTokenizer implements Tokenizer {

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
      final int tagStart = i;
      long scanned = scanTag(buf, i, end, out);
      if (scanned < 0) {
        return (int) scanned;
      }
      int tag = tagOf(scanned);

      int valueStart = equalsAt(scanned) + 1;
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
}
