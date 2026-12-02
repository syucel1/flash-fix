package io.turingfix.core.buffer;

import io.turingfix.core.HotPath;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A fixed region of bytes, usually off-heap, with primitive accessors at absolute offsets.
 *
 * <p>Backed by a {@link ByteBuffer} and the JDK's byte-buffer view var handles, so there is no
 * {@code sun.misc.Unsafe} involved and everything is bounds checked. C2 hoists most of the checks
 * out of counted loops. The buffer's position/limit are never touched by this class, which is what
 * lets NIO channels and the codecs share the same memory.
 *
 * <p>The atomic accessors (acquire/release/CAS) only work on direct buffers and aligned offsets -
 * that's a JDK rule, not ours. Rings allocate direct memory and keep their counters 8-byte aligned.
 *
 * <p>Not thread safe in general; the atomic methods are the exception.
 */
@HotPath
public final class Bytes {

  private static final VarHandle SHORT_LE =
      MethodHandles.byteBufferViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);
  private static final VarHandle SHORT_BE =
      MethodHandles.byteBufferViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
  private static final VarHandle INT_LE =
      MethodHandles.byteBufferViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
  private static final VarHandle INT_BE =
      MethodHandles.byteBufferViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
  private static final VarHandle LONG_LE =
      MethodHandles.byteBufferViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
  private static final VarHandle LONG_BE =
      MethodHandles.byteBufferViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);

  private final ByteBuffer buffer;
  private final int capacity;

  private Bytes(ByteBuffer buffer) {
    this.buffer = buffer;
    this.capacity = buffer.capacity();
  }

  /** Allocates off-heap memory. Contents start zeroed. */
  public static Bytes allocateDirect(int capacity) {
    return new Bytes(ByteBuffer.allocateDirect(capacity));
  }

  /** Heap-backed variant, mainly for tests. Atomic accessors will throw. */
  public static Bytes allocate(int capacity) {
    return new Bytes(ByteBuffer.allocate(capacity));
  }

  /** Wraps an existing buffer, e.g. a mapped file. Uses the whole capacity, ignores position. */
  public static Bytes wrap(ByteBuffer buffer) {
    return new Bytes(buffer);
  }

  public static Bytes wrap(byte[] array) {
    return new Bytes(ByteBuffer.wrap(array));
  }

  public int capacity() {
    return capacity;
  }

  public boolean isDirect() {
    return buffer.isDirect();
  }

  /**
   * The underlying buffer, for handing to NIO. Callers own position and limit; this class never
   * reads them.
   */
  public ByteBuffer byteBuffer() {
    return buffer;
  }

  // ---- single bytes -------------------------------------------------------------------------

  public byte getByte(int index) {
    return buffer.get(index);
  }

  public void putByte(int index, byte value) {
    buffer.put(index, value);
  }

  /** Unsigned byte, 0..255. */
  public int getUnsignedByte(int index) {
    return buffer.get(index) & 0xFF;
  }

  // ---- shorts / ints / longs -----------------------------------------------------------------

  public short getShortLE(int index) {
    return (short) SHORT_LE.get(buffer, index);
  }

  public void putShortLE(int index, short value) {
    SHORT_LE.set(buffer, index, value);
  }

  public short getShortBE(int index) {
    return (short) SHORT_BE.get(buffer, index);
  }

  public void putShortBE(int index, short value) {
    SHORT_BE.set(buffer, index, value);
  }

  public int getIntLE(int index) {
    return (int) INT_LE.get(buffer, index);
  }

  public void putIntLE(int index, int value) {
    INT_LE.set(buffer, index, value);
  }

  public int getIntBE(int index) {
    return (int) INT_BE.get(buffer, index);
  }

  public void putIntBE(int index, int value) {
    INT_BE.set(buffer, index, value);
  }

  public long getLongLE(int index) {
    return (long) LONG_LE.get(buffer, index);
  }

  public void putLongLE(int index, long value) {
    LONG_LE.set(buffer, index, value);
  }

  public long getLongBE(int index) {
    return (long) LONG_BE.get(buffer, index);
  }

  public void putLongBE(int index, long value) {
    LONG_BE.set(buffer, index, value);
  }

  // ---- ordered / atomic (direct + aligned only) ----------------------------------------------

  public int getIntAcquire(int index) {
    return (int) INT_LE.getAcquire(buffer, index);
  }

  public void putIntRelease(int index, int value) {
    INT_LE.setRelease(buffer, index, value);
  }

  public int getIntVolatile(int index) {
    return (int) INT_LE.getVolatile(buffer, index);
  }

  public long getLongAcquire(int index) {
    return (long) LONG_LE.getAcquire(buffer, index);
  }

  public void putLongRelease(int index, long value) {
    LONG_LE.setRelease(buffer, index, value);
  }

  public long getLongVolatile(int index) {
    return (long) LONG_LE.getVolatile(buffer, index);
  }

  public void putLongVolatile(int index, long value) {
    LONG_LE.setVolatile(buffer, index, value);
  }

  public long getLongOpaque(int index) {
    return (long) LONG_LE.getOpaque(buffer, index);
  }

  public void putLongOpaque(int index, long value) {
    LONG_LE.setOpaque(buffer, index, value);
  }

  public long getAndAddLong(int index, long delta) {
    return (long) LONG_LE.getAndAdd(buffer, index, delta);
  }

  public boolean compareAndSetLong(int index, long expected, long value) {
    return LONG_LE.compareAndSet(buffer, index, expected, value);
  }

  // ---- bulk -----------------------------------------------------------------------------------

  public void getBytes(int index, byte[] dst, int dstOffset, int length) {
    buffer.get(index, dst, dstOffset, length);
  }

  public void putBytes(int index, byte[] src, int srcOffset, int length) {
    buffer.put(index, src, srcOffset, length);
  }

  public void putBytes(int index, byte[] src) {
    buffer.put(index, src, 0, src.length);
  }

  /** Copies from another region. See {@link ByteBuffer#put(int, ByteBuffer, int, int)}. */
  public void putBytes(int index, Bytes src, int srcIndex, int length) {
    buffer.put(index, src.buffer, srcIndex, length);
  }

  public void setMemory(int index, int length, byte value) {
    final int end = index + length;
    int i = index;
    if (length >= 8) {
      long pattern = (value & 0xFFL) * 0x0101_0101_0101_0101L;
      for (; i + 8 <= end; i += 8) {
        LONG_LE.set(buffer, i, pattern);
      }
    }
    for (; i < end; i++) {
      buffer.put(i, value);
    }
  }

  /** Copies the region into a new array. Allocates - tests and tools only. */
  public byte[] toByteArray(int index, int length) {
    byte[] out = new byte[length];
    buffer.get(index, out, 0, length);
    return out;
  }

  @Override
  public String toString() {
    return "Bytes[capacity=" + capacity + (buffer.isDirect() ? ", direct]" : ", heap]");
  }
}
