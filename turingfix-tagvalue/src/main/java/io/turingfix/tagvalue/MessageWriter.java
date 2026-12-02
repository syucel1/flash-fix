package io.turingfix.tagvalue;

import static io.turingfix.tagvalue.Tags.EQUALS;
import static io.turingfix.tagvalue.Tags.SOH;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.text.AsciiView;
import io.turingfix.core.text.AsciiNumbers;
import io.turingfix.core.time.TimestampFormatter;
import io.turingfix.core.time.TimestampPrecision;

/**
 * Encodes one message at a time into a caller-owned buffer.
 *
 * <p>BodyLength isn't known until the body is done, so {@link #begin} leaves a gap in front of
 * the body big enough for {@code 8=<begin>|9=<7 digits>|}. {@link #finish} writes the header
 * right-aligned into that gap and appends the trailer, so the finished message starts somewhere
 * inside the gap - use {@link #messageOffset()}, not the offset you passed in.
 *
 * <pre>{@code
 * w.begin(buf, 0, "FIX.4.4", "D")
 *  .putAscii(Tags.SENDER_COMP_ID, "ME")
 *  ...
 * int len = w.finish();
 * channel.write(buf, w.messageOffset(), len);
 * }</pre>
 *
 * Field values are not escaped or checked: writing a SOH inside a value produces a broken
 * message. Use {@link #putData} for binary content.
 *
 * <p>Writing fields before {@code begin} or after {@code finish} throws {@link
 * IllegalStateException} - after {@code finish} the trailer is already written, so anything added
 * would silently end up outside the message.
 */
@HotPath
public final class MessageWriter {

  /** Max digits reserved for BodyLength. 9999999 bytes is far above any sane message size. */
  static final int BODY_LENGTH_DIGITS = 7;

  private final TimestampFormatter timestamps = new TimestampFormatter();

  private Bytes buffer;
  private int start;
  private int bodyStart;
  private int position;
  private int limit;
  private int messageOffset = -1;
  private CharSequence beginString;
  private boolean open;

  /**
   * Starts a message at {@code offset}. Writes MsgType(35) as the first body field. The buffer
   * must have room for the whole message; running out throws {@link IndexOutOfBoundsException}.
   */
  public MessageWriter begin(Bytes buffer, int offset, CharSequence beginString, CharSequence msgType) {
    this.buffer = buffer;
    this.start = offset;
    this.limit = buffer.capacity();
    this.beginString = beginString;
    this.bodyStart = offset + headerReserve(beginString);
    this.position = bodyStart;
    this.messageOffset = -1;
    this.open = true;
    return putAscii(Tags.MSG_TYPE, msgType);
  }

  static int headerReserve(CharSequence beginString) {
    return 2 + beginString.length() + 1 + 2 + BODY_LENGTH_DIGITS + 1;
  }

  public MessageWriter putAscii(int tag, CharSequence value) {
    if (value instanceof AsciiView view) {
      return putBytes(tag, view.bytes(), view.offset(), view.length());
    }
    writeTag(tag);
    int n = value.length();
    ensure(n + 1);
    for (int i = 0; i < n; i++) {
      buffer.putByte(position++, (byte) value.charAt(i));
    }
    buffer.putByte(position++, SOH);
    return this;
  }

  /** Copies the value bytes as-is (e.g. straight from an inbound {@link MessageView}). */
  public MessageWriter putBytes(int tag, Bytes src, int srcOffset, int length) {
    writeTag(tag);
    ensure(length + 1);
    buffer.putBytes(position, src, srcOffset, length);
    position += length;
    buffer.putByte(position++, SOH);
    return this;
  }

  /**
   * Copies the first {@code tag} of an inbound message as-is, e.g. ClOrdID(11) into an
   * ExecutionReport. Does nothing if the message doesn't have it.
   */
  public MessageWriter copyFrom(MessageView source, int tag) {
    int i = source.indexOf(tag);
    return i < 0 ? this : putBytes(tag, source.buffer(), source.valueOffset(i), source.valueLength(i));
  }

  public MessageWriter putLong(int tag, long value) {
    writeTag(tag);
    ensure(21);
    position += AsciiLongs.put(buffer, position, value);
    buffer.putByte(position++, SOH);
    return this;
  }

  public MessageWriter putChar(int tag, char value) {
    writeTag(tag);
    ensure(2);
    buffer.putByte(position++, (byte) value);
    buffer.putByte(position++, SOH);
    return this;
  }

  public MessageWriter putBoolean(int tag, boolean value) {
    return putChar(tag, value ? 'Y' : 'N');
  }

  public MessageWriter putDecimal(int tag, Decimal value) {
    writeTag(tag);
    ensure(Decimal.MAX_DIGITS + 3);
    position += value.format(buffer, position);
    buffer.putByte(position++, SOH);
    return this;
  }

  public MessageWriter putUtcTimestamp(int tag, long epochNanos, TimestampPrecision precision) {
    writeTag(tag);
    ensure(precision.length() + 1);
    position += timestamps.format(buffer, position, epochNanos, precision);
    buffer.putByte(position++, SOH);
    return this;
  }

  /** Writes a length/data pair, e.g. RawDataLength(95)/RawData(96). The data may contain SOH. */
  public MessageWriter putData(int lengthTag, int dataTag, Bytes src, int srcOffset, int length) {
    putLong(lengthTag, length);
    return putBytes(dataTag, src, srcOffset, length);
  }

  /**
   * Writes BeginString and BodyLength into the reserved gap and appends CheckSum(10). Returns the
   * total message length; the message starts at {@link #messageOffset()}.
   */
  public int finish() {
    checkOpen();
    open = false;
    int bodyLength = position - bodyStart;
    int digits = AsciiNumbers.digitCount(bodyLength);
    if (digits > BODY_LENGTH_DIGITS) {
      throw new IllegalStateException("message body too large: " + bodyLength);
    }

    int p = bodyStart - 1;
    buffer.putByte(p, SOH);
    p -= digits;
    AsciiLongs.putPadded(buffer, p, bodyLength, digits);
    p -= 2;
    buffer.putByte(p, (byte) '9');
    buffer.putByte(p + 1, EQUALS);
    buffer.putByte(--p, SOH);
    int n = beginString.length();
    p -= n;
    for (int i = 0; i < n; i++) {
      buffer.putByte(p + i, (byte) beginString.charAt(i));
    }
    p -= 2;
    buffer.putByte(p, (byte) '8');
    buffer.putByte(p + 1, EQUALS);
    messageOffset = p;

    ensure(Trailer.LENGTH);
    position = Trailer.write(buffer, messageOffset, position);
    return position - messageOffset;
  }

  /** Start of the finished message; only valid after {@link #finish()}. */
  public int messageOffset() {
    return messageOffset;
  }

  /** Bytes written to the body so far, MsgType included. */
  public int bodyLength() {
    return position - bodyStart;
  }

  /** Offset the caller passed to {@link #begin}. */
  public int startOffset() {
    return start;
  }

  private void writeTag(int tag) {
    checkOpen();
    ensure(11);
    position += AsciiLongs.putPositive(buffer, position, tag);
    buffer.putByte(position++, EQUALS);
  }

  private void checkOpen() {
    if (!open) {
      throw new IllegalStateException(
          messageOffset < 0 ? "begin() not called" : "message already finished");
    }
  }

  private void ensure(int bytes) {
    if (position + bytes > limit) {
      throw new IndexOutOfBoundsException(
          "message does not fit: need " + bytes + " at " + position + ", limit " + limit);
    }
  }
}
