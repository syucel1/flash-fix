package io.turingfix.core.ring;

import io.turingfix.core.buffer.Bytes;

/**
 * Memory layout shared by the rings, loosely after Aeron's ring buffers.
 *
 * <pre>
 *   [ data: capacity bytes (power of two) ][ trailer ]
 *
 *   record:  int length | int msgType | payload ... | pad to 8
 *   trailer: tail @ +0, head cache @ +128, head @ +256   (each on its own pair of cache lines)
 * </pre>
 *
 * A record is visible once its length is published as a positive number. Padding records fill
 * the gap at the end of the buffer when a record would otherwise wrap.
 */
public final class RingLayout {

  static final int HEADER_LENGTH = 8;
  static final int ALIGNMENT = 8;
  static final int PADDING_MSG_TYPE = -1;

  static final int TAIL_OFFSET = 0;
  static final int HEAD_CACHE_OFFSET = 128;
  static final int HEAD_OFFSET = 256;
  static final int TRAILER_LENGTH = 384;

  private RingLayout() {}

  static int align(int value) {
    return (value + ALIGNMENT - 1) & -ALIGNMENT;
  }

  /** Checks the region and returns the data capacity. */
  static int checkAndGetCapacity(Bytes bytes) {
    if (!bytes.isDirect()) {
      throw new IllegalArgumentException("rings need direct memory for the atomic counters");
    }
    int capacity = bytes.capacity() - TRAILER_LENGTH;
    if (capacity <= 0 || Integer.bitCount(capacity) != 1) {
      throw new IllegalArgumentException(
          "data capacity must be a power of two, got " + capacity + " (+" + TRAILER_LENGTH + ")");
    }
    return capacity;
  }

  /** Bytes to allocate for a ring holding {@code capacity} bytes of records. */
  public static int totalLength(int capacity) {
    return capacity + TRAILER_LENGTH;
  }
}
