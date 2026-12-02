package io.turingfix.core.text;

import io.turingfix.core.HotPath;
import java.nio.charset.StandardCharsets;

/**
 * Fixed-capacity, caller-owned ASCII text. Use it to keep a value (a ClOrdID, a symbol) after the
 * callback that produced the view has returned.
 *
 * <p>Characters above 0x7F are truncated to their low byte; FIX tagvalue is single-byte anyway.
 */
@HotPath
public final class MutableAsciiBuffer implements CharSequence {

  private final byte[] data;
  private int length;

  public MutableAsciiBuffer(int capacity) {
    this.data = new byte[capacity];
  }

  public int capacity() {
    return data.length;
  }

  @Override
  public int length() {
    return length;
  }

  @Override
  public char charAt(int index) {
    if (index >= length) {
      throw new IndexOutOfBoundsException(index);
    }
    return (char) (data[index] & 0xFF);
  }

  public MutableAsciiBuffer clear() {
    length = 0;
    return this;
  }

  /** Replaces the content. Throws if it doesn't fit - silently truncating IDs is worse. */
  public MutableAsciiBuffer set(CharSequence value) {
    length = 0;
    return append(value);
  }

  public MutableAsciiBuffer append(CharSequence value) {
    final int n = value.length();
    ensureRoom(n);
    for (int i = 0; i < n; i++) {
      data[length + i] = (byte) value.charAt(i);
    }
    length += n;
    return this;
  }

  public MutableAsciiBuffer append(char c) {
    ensureRoom(1);
    data[length++] = (byte) c;
    return this;
  }

  /** Appends a non-negative or negative long in decimal. */
  public MutableAsciiBuffer append(long value) {
    if (value == Long.MIN_VALUE) {
      return append("-9223372036854775808");
    }
    if (value < 0) {
      append('-');
      value = -value;
    }
    int digits = AsciiNumbers.digitCount(value);
    ensureRoom(digits);
    int pos = length + digits;
    do {
      data[--pos] = (byte) ('0' + (value % 10));
      value /= 10;
    } while (value != 0);
    length += digits;
    return this;
  }

  /** Raw access for encoders; valid bytes are [0, length()). */
  public byte[] array() {
    return data;
  }

  public boolean contentEquals(CharSequence other) {
    if (other.length() != length) {
      return false;
    }
    for (int i = 0; i < length; i++) {
      if ((data[i] & 0xFF) != other.charAt(i)) {
        return false;
      }
    }
    return true;
  }

  @Override
  public CharSequence subSequence(int start, int end) {
    return toString().subSequence(start, end);
  }

  @Override
  public String toString() {
    return new String(data, 0, length, StandardCharsets.US_ASCII);
  }

  private void ensureRoom(int extra) {
    if (length + extra > data.length) {
      throw new IllegalArgumentException(
          "value does not fit: " + (length + extra) + " > capacity " + data.length);
    }
  }
}
