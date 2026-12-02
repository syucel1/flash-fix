package io.turingfix.core.ring;

import static io.turingfix.core.ring.RingLayout.HEADER_LENGTH;
import static io.turingfix.core.ring.RingLayout.HEAD_OFFSET;
import static io.turingfix.core.ring.RingLayout.PADDING_MSG_TYPE;
import static io.turingfix.core.ring.RingLayout.TAIL_OFFSET;
import static io.turingfix.core.ring.RingLayout.align;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;

/**
 * Single-producer single-consumer ring of variable-length records over off-heap memory.
 *
 * <p>Used between a shard and the service thread (log records, counters) where each side is one
 * thread. Cheaper than {@link ManyToOneRing}: no CAS, the producer owns the tail outright.
 */
@HotPath
public final class OneToOneRing {

  private final Bytes buffer;
  private final int capacity;
  private final int mask;
  private final int maxRecordLength;
  private final int trailer;

  // producer-local
  private long headCache;

  public OneToOneRing(Bytes buffer) {
    this.buffer = buffer;
    this.capacity = RingLayout.checkAndGetCapacity(buffer);
    this.mask = capacity - 1;
    this.maxRecordLength = capacity / 8;
    this.trailer = capacity;
  }

  public static OneToOneRing allocate(int capacity) {
    return new OneToOneRing(Bytes.allocateDirect(RingLayout.totalLength(capacity)));
  }

  public int capacity() {
    return capacity;
  }

  public int maxPayloadLength() {
    return maxRecordLength - HEADER_LENGTH;
  }

  /** Producer side. Returns false if there is not enough space right now. */
  public boolean write(int msgType, Bytes src, int offset, int length) {
    checkMsgType(msgType);
    int recordLength = length + HEADER_LENGTH;
    if (recordLength > maxRecordLength) {
      throw new IllegalArgumentException("record too long: " + length);
    }
    int required = align(recordLength);
    long tail = buffer.getLongOpaque(trailer + TAIL_OFFSET);
    int index = (int) tail & mask;
    int toEnd = capacity - index;
    int padding = required > toEnd ? toEnd : 0;

    if (required + padding > capacity - (int) (tail - headCache)) {
      headCache = buffer.getLongAcquire(trailer + HEAD_OFFSET);
      if (required + padding > capacity - (int) (tail - headCache)) {
        return false;
      }
    }

    if (padding != 0) {
      buffer.putIntLE(index + 4, PADDING_MSG_TYPE);
      buffer.putIntRelease(index, padding);
      index = 0;
    }
    buffer.putIntLE(index + 4, msgType);
    buffer.putBytes(index + HEADER_LENGTH, src, offset, length);
    buffer.putIntRelease(index, recordLength);
    buffer.putLongRelease(trailer + TAIL_OFFSET, tail + padding + required);
    return true;
  }

  /** Consumer side. Delivers up to {@code limit} records; returns how many were delivered. */
  public int read(RecordHandler handler, int limit) {
    long head = buffer.getLongOpaque(trailer + HEAD_OFFSET);
    int headIndex = (int) head & mask;
    int contiguous = capacity - headIndex;
    int bytesRead = 0;
    int count = 0;
    try {
      while (bytesRead < contiguous && count < limit) {
        int recordIndex = headIndex + bytesRead;
        int recordLength = buffer.getIntVolatile(recordIndex);
        if (recordLength <= 0) {
          break;
        }
        bytesRead += align(recordLength);
        int msgType = buffer.getIntLE(recordIndex + 4);
        if (msgType == PADDING_MSG_TYPE) {
          continue;
        }
        count++;
        handler.onRecord(
            msgType, buffer, recordIndex + HEADER_LENGTH, recordLength - HEADER_LENGTH);
      }
    } finally {
      if (bytesRead > 0) {
        buffer.setMemory(headIndex, bytesRead, (byte) 0);
        buffer.putLongRelease(trailer + HEAD_OFFSET, head + bytesRead);
      }
    }
    return count;
  }

  /** Approximate number of bytes waiting. */
  public int size() {
    long head = buffer.getLongVolatile(trailer + HEAD_OFFSET);
    long tail = buffer.getLongVolatile(trailer + TAIL_OFFSET);
    return (int) (tail - head);
  }

  static void checkMsgType(int msgType) {
    if (msgType < 1) {
      throw new IllegalArgumentException("msgType must be positive: " + msgType);
    }
  }
}
