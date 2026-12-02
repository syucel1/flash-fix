package io.turingfix.tagvalue;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;

/**
 * FIX CheckSum(10): sum of all bytes before the {@code 10=} field, modulo 256.
 *
 * <p>Sums 8 bytes at a time by splitting each long into two sets of 16-bit lanes, so it is one
 * load and a couple of adds per 8 bytes instead of 8 loads.
 */
@HotPath
public final class Checksum {

  private static final long EVEN_BYTES = 0x00FF_00FF_00FF_00FFL;

  private Checksum() {}

  public static int compute(Bytes bytes, int offset, int length) {
    final int end = offset + length;
    int i = offset;
    long lanes = 0;
    for (; i + 8 <= end; i += 8) {
      long chunk = bytes.getLongLE(i);
      lanes += (chunk & EVEN_BYTES) + ((chunk >>> 8) & EVEN_BYTES);
    }
    long sum =
        (lanes & 0xFFFF) + ((lanes >>> 16) & 0xFFFF) + ((lanes >>> 32) & 0xFFFF) + (lanes >>> 48);
    for (; i < end; i++) {
      sum += bytes.getUnsignedByte(i);
    }
    return (int) (sum & 0xFF);
  }

  /** Byte-at-a-time version. Slow; used as the reference in tests. */
  public static int computeSimple(Bytes bytes, int offset, int length) {
    int sum = 0;
    for (int i = offset; i < offset + length; i++) {
      sum += bytes.getUnsignedByte(i);
    }
    return sum & 0xFF;
  }

  /** Sum of a byte array; handy for pre-computing constant segments. */
  public static int sumOf(byte[] bytes) {
    int sum = 0;
    for (byte b : bytes) {
      sum += b & 0xFF;
    }
    return sum;
  }
}
