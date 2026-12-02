package io.turingfix.session;

import io.turingfix.core.buffer.Bytes;
import java.util.Arrays;

/**
 * Keeps sent messages in one growable off-heap arena with an offset table indexed by sequence
 * number. Storing allocates only when the arena or the table has to grow, which a sensibly sized
 * store does at startup and then never again. Not thread-safe: the session's thread owns it.
 */
public final class InMemoryMessageStore implements MessageStore {

  private Bytes arena;
  private int used;
  private long[] index = new long[1024]; // by seq: offset << 32 | length, 0 = not stored
  private int nextSender = 1;
  private int nextTarget = 1;

  public InMemoryMessageStore() {
    this(1 << 20);
  }

  public InMemoryMessageStore(int initialBytes) {
    arena = Bytes.allocateDirect(initialBytes);
  }

  @Override
  public int nextSenderSeqNum() {
    return nextSender;
  }

  @Override
  public int nextTargetSeqNum() {
    return nextTarget;
  }

  @Override
  public void setNextSenderSeqNum(int seq) {
    nextSender = seq;
  }

  @Override
  public void setNextTargetSeqNum(int seq) {
    nextTarget = seq;
  }

  @Override
  public void store(int seqNum, Bytes buffer, int offset, int length) {
    if (seqNum <= 0) {
      throw new IllegalArgumentException("sequence numbers start at 1: " + seqNum);
    }
    if (used + length > arena.capacity()) {
      Bytes bigger = Bytes.allocateDirect(Math.max(arena.capacity() * 2, used + length));
      bigger.putBytes(0, arena, 0, used);
      arena = bigger;
    }
    if (seqNum >= index.length) {
      index = Arrays.copyOf(index, Math.max(index.length * 2, seqNum + 1));
    }
    arena.putBytes(used, buffer, offset, length);
    index[seqNum] = ((long) used << 32) | (length & 0xFFFF_FFFFL);
    used += length;
  }

  @Override
  public void get(int from, int to, Visitor visitor) {
    int last = Math.min(to, index.length - 1);
    for (int seq = Math.max(1, from); seq <= last; seq++) {
      long e = index[seq];
      if (e != 0) {
        visitor.onMessage(seq, arena, (int) (e >>> 32), (int) e);
      }
    }
  }

  @Override
  public void reset() {
    used = 0;
    Arrays.fill(index, 0);
    nextSender = 1;
    nextTarget = 1;
  }

  /** Bytes held, for metrics. */
  public int bytesStored() {
    return used;
  }
}
