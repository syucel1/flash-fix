package io.turingfix.core.text;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import java.nio.charset.StandardCharsets;

/**
 * Reusable {@link CharSequence} over ASCII bytes somewhere in a {@link Bytes}.
 *
 * <p>The view is re-pointed with {@link #wrap}, it never copies. Anything holding on to a view
 * after the underlying bytes change will see the new bytes - that is the deal with flyweights.
 *
 * <p>{@link #equals}/{@link #hashCode} follow the content, like {@link String}, so views can be
 * compared to literals with {@link #contentEquals(CharSequence)} without allocating.
 */
@HotPath
public final class AsciiView implements CharSequence, Comparable<CharSequence> {

  private Bytes bytes;
  private int offset;
  private int length;

  public AsciiView() {}

  public AsciiView(Bytes bytes, int offset, int length) {
    wrap(bytes, offset, length);
  }

  public AsciiView wrap(Bytes bytes, int offset, int length) {
    this.bytes = bytes;
    this.offset = offset;
    this.length = length;
    return this;
  }

  public void reset() {
    bytes = null;
    offset = 0;
    length = 0;
  }

  public Bytes bytes() {
    return bytes;
  }

  public int offset() {
    return offset;
  }

  @Override
  public int length() {
    return length;
  }

  @Override
  public char charAt(int index) {
    if (index < 0 || index >= length) {
      throw new IndexOutOfBoundsException(index);
    }
    return (char) bytes.getUnsignedByte(offset + index);
  }

  public byte byteAt(int index) {
    return bytes.getByte(offset + index);
  }

  /** Allocates a new view. Fine in tools, not on the hot path. */
  @Override
  public CharSequence subSequence(int start, int end) {
    if (start < 0 || end > length || start > end) {
      throw new IndexOutOfBoundsException("[" + start + ", " + end + ") of " + length);
    }
    return new AsciiView(bytes, offset + start, end - start);
  }

  public boolean contentEquals(CharSequence other) {
    if (other == null || other.length() != length) {
      return false;
    }
    for (int i = 0; i < length; i++) {
      if (bytes.getUnsignedByte(offset + i) != other.charAt(i)) {
        return false;
      }
    }
    return true;
  }

  public boolean contentEquals(byte[] ascii) {
    if (ascii.length != length) {
      return false;
    }
    for (int i = 0; i < length; i++) {
      if (bytes.getByte(offset + i) != ascii[i]) {
        return false;
      }
    }
    return true;
  }

  /** Copies the content into {@code dst} at {@code dstOffset}. */
  public void copyTo(byte[] dst, int dstOffset) {
    bytes.getBytes(offset, dst, dstOffset, length);
  }

  @Override
  public int compareTo(CharSequence other) {
    return CharSequence.compare(this, other);
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof CharSequence cs && contentEquals(cs);
  }

  @Override
  public int hashCode() {
    // same as String.hashCode for ASCII content
    int h = 0;
    for (int i = 0; i < length; i++) {
      h = 31 * h + bytes.getUnsignedByte(offset + i);
    }
    return h;
  }

  /** Allocates. */
  @Override
  public String toString() {
    if (length == 0) {
      return "";
    }
    byte[] tmp = new byte[length];
    bytes.getBytes(offset, tmp, 0, length);
    return new String(tmp, StandardCharsets.US_ASCII);
  }
}
