package io.turingfix.core.ring;

import static io.turingfix.core.ring.RingLayout.HEADER_LENGTH;
import static io.turingfix.core.ring.RingLayout.HEAD_CACHE_OFFSET;
import static io.turingfix.core.ring.RingLayout.HEAD_OFFSET;
import static io.turingfix.core.ring.RingLayout.PADDING_MSG_TYPE;
import static io.turingfix.core.ring.RingLayout.TAIL_OFFSET;
import static io.turingfix.core.ring.RingLayout.align;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;

/**
 * Multi-producer single-consumer ring. Application threads use it to hand pre-encoded messages to
 * the shard that owns a session.
 *
 * <p>Producers claim space with a CAS on the tail, write the record with a negative length (so the
 * consumer won't look at it yet) and publish by storing the positive length. The consumer stops at
 * the first record that isn't published, which keeps delivery in claim order.
 */
@HotPath
public final class ManyToOneRing {

  private final Bytes buffer;
  private final int capacity;
  private final int mask;
  private final int maxRecordLength;
  private final int trailer;

  public ManyToOneRing(Bytes buffer) {
    this.buffer = buffer;
    this.capacity = RingLayout.checkAndGetCapacity(buffer);
    this.mask = capacity - 1;
    this.maxRecordLength = capacity / 8;
    this.trailer = capacity;
  }

  public static ManyToOneRing allocate(int capacity) {
    return new ManyToOneRing(Bytes.allocateDirect(RingLayout.totalLength(capacity)));
  }

  public int capacity() {
    return capacity;
  }

  public int maxPayloadLength() {
    return maxRecordLength - HEADER_LENGTH;
  }

  /** Any thread. Returns false when the ring is full. */
  public boolean write(int msgType, Bytes src, int offset, int length) {
    OneToOneRing.checkMsgType(msgType);
    int recordLength = length + HEADER_LENGTH;
    if (recordLength > maxRecordLength) {
      throw new IllegalArgumentException("record too long: " + length);
    }
    int required = align(recordLength);

    long head = buffer.getLongVolatile(trailer + HEAD_CACHE_OFFSET);
    long tail;
    int padding;
    do {
      tail = buffer.getLongVolatile(trailer + TAIL_OFFSET);
      int tailIndex = (int) tail & mask;
      int toEnd = capacity - tailIndex;
      padding = required > toEnd ? toEnd : 0;
      int needed = required + padding;
      if (needed > capacity - (int) (tail - head)) {
        head = buffer.getLongVolatile(trailer + HEAD_OFFSET);
        if (needed > capacity - (int) (tail - head)) {
          return false;
        }
        buffer.putLongRelease(trailer + HEAD_CACHE_OFFSET, head);
      }
    } while (!buffer.compareAndSetLong(trailer + TAIL_OFFSET, tail, tail + required + padding));

    int index = (int) tail & mask;
    if (padding != 0) {
      buffer.putIntLE(index + 4, PADDING_MSG_TYPE);
      buffer.putIntRelease(index, padding);
      index = 0;
    }
    buffer.putIntRelease(index, -recordLength);
    buffer.putIntLE(index + 4, msgType);
    buffer.putBytes(index + HEADER_LENGTH, src, offset, length);
    buffer.putIntRelease(index, recordLength);
    return true;
  }

  /** Consumer thread only. */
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

  public int size() {
    long head = buffer.getLongVolatile(trailer + HEAD_OFFSET);
    long tail = buffer.getLongVolatile(trailer + TAIL_OFFSET);
    return (int) (tail - head);
  }
}
