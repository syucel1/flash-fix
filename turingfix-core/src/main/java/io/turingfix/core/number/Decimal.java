package io.turingfix.core.number;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.text.AsciiNumbers;

/**
 * Mutable fixed-point decimal: {@code mantissa * 10^-scale}. Used for FIX Price, Qty, Amt and
 * friends instead of {@code double} or {@code BigDecimal}.
 *
 * <p>Instances are holders - decoders write into one you own, so nothing is allocated per field.
 * The scale is kept as parsed ({@code "1.50"} stays scale 2) because some venues care about the
 * number of decimals they get back; {@link #compareTo} and {@link #equals} are numeric though.
 */
@HotPath
public final class Decimal implements Comparable<Decimal> {

  public static final int MAX_SCALE = 18;
  public static final int MAX_DIGITS = 18;

  private static final long[] POW10 = new long[MAX_SCALE + 1];

  static {
    long p = 1;
    for (int i = 0; i <= MAX_SCALE; i++) {
      POW10[i] = p;
      p *= 10;
    }
  }

  private long mantissa;
  private int scale;

  public Decimal() {}

  public Decimal(long mantissa, int scale) {
    set(mantissa, scale);
  }

  public Decimal set(long mantissa, int scale) {
    if (scale < 0 || scale > MAX_SCALE) {
      throw new IllegalArgumentException("scale out of range: " + scale);
    }
    this.mantissa = mantissa;
    this.scale = scale;
    return this;
  }

  public Decimal set(Decimal other) {
    this.mantissa = other.mantissa;
    this.scale = other.scale;
    return this;
  }

  public long mantissa() {
    return mantissa;
  }

  public int scale() {
    return scale;
  }

  public boolean isZero() {
    return mantissa == 0;
  }

  /**
   * Parses a FIX float ({@code -?\d*(\.\d*)?}, at least one digit). Leading zeros don't count
   * towards the 18 digit limit. Returns {@link Status#OK} or {@link Status#INVALID_DECIMAL}; on
   * failure this decimal is left unchanged.
   */
  public int parse(Bytes bytes, int offset, int length) {
    int i = offset;
    final int end = offset + length;
    if (i == end) {
      return Status.INVALID_DECIMAL;
    }
    boolean negative = bytes.getByte(i) == '-';
    if (negative) {
      i++;
    }
    long value = 0;
    int digits = 0;
    int significant = 0;
    int newScale = 0;
    boolean seenPoint = false;
    for (; i < end; i++) {
      byte b = bytes.getByte(i);
      if (b == '.') {
        if (seenPoint) {
          return Status.INVALID_DECIMAL;
        }
        seenPoint = true;
        continue;
      }
      int d = b - '0';
      if (d < 0 || d > 9) {
        return Status.INVALID_DECIMAL;
      }
      digits++;
      if (seenPoint) {
        newScale++;
      }
      if (value != 0 || d != 0) {
        if (++significant > MAX_DIGITS) {
          return Status.INVALID_DECIMAL;
        }
      }
      value = value * 10 + d;
    }
    if (digits == 0 || newScale > MAX_SCALE) {
      return Status.INVALID_DECIMAL;
    }
    this.mantissa = negative ? -value : value;
    this.scale = newScale;
    return Status.OK;
  }

  /** Convenience overload for tests and config. Allocates a scratch buffer, so not for hot code. */
  public int parse(CharSequence text) {
    Bytes tmp = Bytes.allocate(text.length());
    for (int i = 0; i < text.length(); i++) {
      tmp.putByte(i, (byte) text.charAt(i));
    }
    return parse(tmp, 0, text.length());
  }

  /** Number of bytes {@link #format} will write. */
  public int formattedLength() {
    long abs = Math.abs(mantissa);
    int digits = AsciiNumbers.digitCount(abs);
    int len = mantissa < 0 ? 1 : 0;
    if (scale == 0) {
      return len + digits;
    }
    return len + Math.max(digits, scale + 1) + 1;
  }

  /**
   * Writes the value at {@code index} with exactly {@link #scale()} decimals; returns bytes
   * written.
   */
  public int format(Bytes bytes, int index) {
    if (scale == 0) {
      return AsciiLongs.put(bytes, index, mantissa);
    }
    int pos = index;
    long abs = mantissa;
    if (mantissa < 0) {
      bytes.putByte(pos++, (byte) '-');
      abs = -mantissa;
    }
    long unit = POW10[scale];
    long whole = abs / unit;
    long fraction = abs % unit;
    pos += AsciiLongs.putPositive(bytes, pos, whole);
    bytes.putByte(pos++, (byte) '.');
    // fraction is printed zero padded to 'scale' digits
    int pad = whole == 0 ? scale - AsciiNumbers.digitCount(mantissa) : 0;
    if (pad > 0) {
      bytes.setMemory(pos, pad, (byte) '0');
      pos += pad;
      AsciiLongs.putPositive(bytes, pos, fraction);
      pos += scale - pad;
    } else {
      AsciiLongs.putPadded(bytes, pos, fraction, scale);
      pos += scale;
    }
    return pos - index;
  }

  public double toDouble() {
    return (double) mantissa / POW10[scale];
  }

  @Override
  public int compareTo(Decimal o) {
    if (scale == o.scale) {
      return Long.compare(mantissa, o.mantissa);
    }
    // bring both to the larger scale; fall back to double if that would overflow
    int s = Math.max(scale, o.scale);
    long a = rescaleOrSentinel(mantissa, s - scale);
    long b = rescaleOrSentinel(o.mantissa, s - o.scale);
    if (a == Long.MIN_VALUE || b == Long.MIN_VALUE) {
      return Double.compare(toDouble(), o.toDouble());
    }
    return Long.compare(a, b);
  }

  private static long rescaleOrSentinel(long m, int extraScale) {
    if (extraScale == 0) {
      return m;
    }
    long f = POW10[extraScale];
    long r = m * f;
    if (m != 0 && r / f != m) {
      return Long.MIN_VALUE;
    }
    return r;
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof Decimal d && compareTo(d) == 0;
  }

  @Override
  public int hashCode() {
    long m = mantissa;
    if (m == 0) {
      return 0;
    }
    int s = scale;
    while (s > 0 && m % 10 == 0) {
      m /= 10;
      s--;
    }
    return Long.hashCode(m) * 31 + s;
  }

  /** Allocates. */
  @Override
  public String toString() {
    Bytes tmp = Bytes.allocate(formattedLength());
    int n = format(tmp, 0);
    return new String(tmp.toByteArray(0, n), java.nio.charset.StandardCharsets.US_ASCII);
  }
}
