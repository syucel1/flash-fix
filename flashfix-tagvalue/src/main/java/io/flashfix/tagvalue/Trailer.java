package io.flashfix.tagvalue;

import static io.flashfix.tagvalue.Tags.SOH;

import io.flashfix.core.HotPath;
import io.flashfix.core.buffer.Bytes;
import io.flashfix.core.number.AsciiLongs;

/** The {@code 10=nnn<SOH>} trailer: always exactly seven bytes. */
@HotPath
final class Trailer {

  static final int LENGTH = 7;

  private Trailer() {}

  /**
   * Appends the trailer at {@code position}, with the checksum of everything from {@code
   * messageOffset} up to it. Returns the position after the trailer.
   */
  static int write(Bytes buf, int messageOffset, int position) {
    int sum = Checksum.compute(buf, messageOffset, position - messageOffset);
    buf.putByte(position, (byte) '1');
    buf.putByte(position + 1, (byte) '0');
    buf.putByte(position + 2, Tags.EQUALS);
    AsciiLongs.putPadded(buf, position + 3, sum, 3);
    buf.putByte(position + 6, SOH);
    return position + LENGTH;
  }

  /** True if the seven bytes at {@code at} look like a trailer (digits not checked). */
  static boolean isAt(Bytes buf, int at) {
    return buf.getByte(at) == '1'
        && buf.getByte(at + 1) == '0'
        && buf.getByte(at + 2) == Tags.EQUALS
        && buf.getByte(at + 6) == SOH;
  }
}
