package io.turingfix.tagvalue;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.time.TimestampFormatter;
import io.turingfix.core.time.TimestampPrecision;

/**
 * Turns a stored outbound message into its retransmission for a ResendRequest:
 *
 * <ul>
 *   <li>SendingTime(52) gets the current time,
 *   <li>PossDupFlag(43)=Y is added (or replaces an existing 43),
 *   <li>OrigSendingTime(122) carries the old 52 - unless the message already had a 122 from an
 *       earlier resend, in which case that one is kept,
 *   <li>BodyLength(9) and CheckSum(10) are recalculated.
 * </ul>
 *
 * Everything else, including data fields, is copied byte for byte. The source message must have
 * been tokenized into {@code fields} first.
 */
@HotPath
public final class ResendStamper {

  private static final byte SOH = 1;

  private final TimestampFormatter timestamps = new TimestampFormatter();
  private final TimestampPrecision precision;

  public ResendStamper(TimestampPrecision precision) {
    this.precision = precision;
  }

  /**
   * Writes the re-stamped copy of {@code src[offset, offset + length)} to {@code out} at {@code
   * outOffset}. Returns the new length, or {@link Status#MALFORMED_FIELD} if the source has no
   * BodyLength or SendingTime, or {@link Status#BUFFER_TOO_SMALL}.
   */
  public int restamp(
      Bytes src, int offset, int length, FieldIndex fields, long nowNanos, Bytes out, int outOffset) {
    int n = fields.count;
    if (n < 3 || fields.tags[1] != Tags.BODY_LENGTH || fields.indexOf(Tags.SENDING_TIME) < 0) {
      return Status.MALFORMED_FIELD;
    }
    // worst case: everything plus 43=Y, 122=<ts>, a longer 52 and the trailer
    if (outOffset + length + 2 * (precision.length() + 6) + 16 > out.capacity()) {
      return Status.BUFFER_TOO_SMALL;
    }

    // 8=...|9= is reused as-is; only the length digits change
    int lengthDigitsAt = fields.offsets[1];
    int lengthDigits = fields.lengths[1];
    int prefix = lengthDigitsAt + lengthDigits + 1 - offset;
    out.putBytes(outOffset, src, offset, prefix);
    int pos = outOffset + prefix;
    int bodyStart = pos;

    boolean hasOrigSendingTime = fields.indexOf(Tags.ORIG_SENDING_TIME) >= 0;
    int last = fields.tags[n - 1] == Tags.CHECKSUM ? n - 1 : n;
    for (int i = 2; i < last; i++) {
      int tag = fields.tags[i];
      if (tag == Tags.POSS_DUP_FLAG) {
        continue;
      }
      if (tag == Tags.SENDING_TIME) {
        pos = writeTag(out, pos, Tags.SENDING_TIME);
        pos += timestamps.format(out, pos, nowNanos, precision);
        out.putByte(pos++, SOH);
        pos = writeTag(out, pos, Tags.POSS_DUP_FLAG);
        out.putByte(pos++, (byte) 'Y');
        out.putByte(pos++, SOH);
        if (!hasOrigSendingTime) {
          pos = writeTag(out, pos, Tags.ORIG_SENDING_TIME);
          out.putBytes(pos, src, fields.offsets[i], fields.lengths[i]);
          pos += fields.lengths[i];
          out.putByte(pos++, SOH);
        }
        continue;
      }
      // tag=value| copied raw
      int from = fields.offsets[i] - tagWidth(tag) - 1;
      int span = fields.offsets[i] + fields.lengths[i] + 1 - from;
      out.putBytes(pos, src, from, span);
      pos += span;
    }

    int bodyLength = pos - bodyStart;
    AsciiLongs.putPadded(out, outOffset + (lengthDigitsAt - offset), bodyLength, lengthDigits);

    int sum = Checksum.compute(out, outOffset, pos - outOffset);
    pos = writeTag(out, pos, Tags.CHECKSUM);
    AsciiLongs.putPadded(out, pos, sum, 3);
    pos += 3;
    out.putByte(pos++, SOH);
    return pos - outOffset;
  }

  private static int writeTag(Bytes out, int pos, int tag) {
    pos += AsciiLongs.putPositive(out, pos, tag);
    out.putByte(pos, (byte) '=');
    return pos + 1;
  }

  private static int tagWidth(int tag) {
    return tag < 10 ? 1 : tag < 100 ? 2 : tag < 1000 ? 3 : tag < 10_000 ? 4 : MessageWriter.digitCount(tag);
  }
}
