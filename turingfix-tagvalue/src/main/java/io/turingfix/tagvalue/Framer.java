package io.turingfix.tagvalue;

import static io.turingfix.tagvalue.Tags.SOH;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;

/**
 * Finds message boundaries in a byte stream using BeginString(8), BodyLength(9) and CheckSum(10).
 *
 * <p>{@link #frame} looks at the bytes starting at {@code offset} and answers one of:
 *
 * <ul>
 *   <li>{@code > 0}: a complete message of that many bytes starts at offset
 *   <li>{@code 0}: not enough bytes yet, call again when more arrive
 *   <li>{@link Status#GARBLED} or {@link Status#MESSAGE_TOO_LARGE}: drop {@link #skipLength()}
 *       bytes and try again
 * </ul>
 *
 * The session spec says garbled messages are ignored without touching the sequence numbers, so
 * the caller only needs to count and log them.
 */
@HotPath
public final class Framer {

  private static final int MAX_BEGIN_STRING = 16; // "8=FIXT.1.1" plus room
  private static final int MAX_BODY_LENGTH_DIGITS = 7;
  private static final int TRAILER_LENGTH = 7; // "10=nnn" + SOH

  private final int maxMessageSize;
  private final boolean validateChecksum;
  private int skip;

  public Framer(int maxMessageSize, boolean validateChecksum) {
    this.maxMessageSize = maxMessageSize;
    this.validateChecksum = validateChecksum;
  }

  /** Bytes to discard after a negative result from {@link #frame}. */
  public int skipLength() {
    return skip;
  }

  public int frame(Bytes buf, int offset, int length) {
    skip = 0;
    if (length < 2) {
      return 0;
    }
    if (buf.getByte(offset) != '8' || buf.getByte(offset + 1) != '=') {
      return garbled(buf, offset, length);
    }

    // BeginString value ends at the first SOH
    int limit = Math.min(length, MAX_BEGIN_STRING + 2);
    int beginEnd = indexOfSoh(buf, offset + 2, offset + limit);
    if (beginEnd < 0) {
      return length < MAX_BEGIN_STRING + 2 ? 0 : garbled(buf, offset, length);
    }

    int p = beginEnd + 1; // start of "9="
    int end = offset + length;
    if (end - p < 3) {
      return 0;
    }
    if (buf.getByte(p) != '9' || buf.getByte(p + 1) != '=') {
      return garbled(buf, offset, length);
    }
    int digitsStart = p + 2;
    int lenEnd = indexOfSoh(buf, digitsStart, Math.min(end, digitsStart + MAX_BODY_LENGTH_DIGITS + 1));
    if (lenEnd < 0) {
      return end - digitsStart <= MAX_BODY_LENGTH_DIGITS ? 0 : garbled(buf, offset, length);
    }
    long bodyLength = AsciiLongs.parse(buf, digitsStart, lenEnd - digitsStart);
    if (bodyLength <= 0) {
      return garbled(buf, offset, length);
    }
    if (bodyLength > maxMessageSize) {
      skip = lenEnd + 1 - offset;
      return Status.MESSAGE_TOO_LARGE;
    }

    int headerLength = lenEnd + 1 - offset;
    int total = headerLength + (int) bodyLength + TRAILER_LENGTH;
    if (length < total) {
      return 0;
    }

    int t = offset + total - TRAILER_LENGTH;
    if (buf.getByte(t) != '1'
        || buf.getByte(t + 1) != '0'
        || buf.getByte(t + 2) != '='
        || buf.getByte(t + 6) != SOH) {
      return garbled(buf, offset, length);
    }
    if (validateChecksum) {
      long expected = AsciiLongs.parse(buf, t + 3, 3);
      if (expected != Checksum.compute(buf, offset, total - TRAILER_LENGTH)) {
        skip = total;
        return Status.GARBLED;
      }
    }
    return total;
  }

  // Resync on the next "<SOH>8=" - the start of what looks like another message.
  private int garbled(Bytes buf, int offset, int length) {
    int end = offset + length;
    for (int i = offset + 1; i < end - 2; i++) {
      if (buf.getByte(i) == SOH && buf.getByte(i + 1) == '8' && buf.getByte(i + 2) == '=') {
        skip = i + 1 - offset;
        return Status.GARBLED;
      }
    }
    // keep the last two bytes, they might be the start of "8=" split across reads
    skip = Math.max(1, length - 2);
    return Status.GARBLED;
  }

  private static int indexOfSoh(Bytes buf, int from, int to) {
    for (int i = from; i < to; i++) {
      if (buf.getByte(i) == SOH) {
        return i;
      }
    }
    return -1;
  }
}
