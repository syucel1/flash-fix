package io.turingfix.session;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;

/**
 * Messages that arrived ahead of a sequence gap, kept until the gap is filled so they don't have
 * to be resent. Bounded: when it's full new messages are simply not held - the ResendRequest
 * brings them back anyway, so a full queue costs bandwidth, not correctness.
 *
 * <p>Out-of-order arrivals are almost always in increasing order, so entries are kept sorted by
 * sequence number in plain arrays; the byte arena is reused once the queue empties.
 */
@HotPath
final class HoldQueue {

  private final Bytes arena;
  private final int[] seqs;
  private final int[] offsets;
  private final int[] lengths;
  private int count;
  private int used;

  HoldQueue(int maxBytes, int maxMessages) {
    this.arena = Bytes.allocateDirect(maxBytes);
    this.seqs = new int[maxMessages];
    this.offsets = new int[maxMessages];
    this.lengths = new int[maxMessages];
  }

  /** Keeps a copy; false if it doesn't fit or that sequence number is already held. */
  boolean hold(int seq, Bytes buf, int offset, int length) {
    if (count == seqs.length || used + length > arena.capacity()) {
      return false;
    }
    int at = count;
    while (at > 0 && seqs[at - 1] > seq) {
      at--;
    }
    if (at > 0 && seqs[at - 1] == seq) {
      return false;
    }
    System.arraycopy(seqs, at, seqs, at + 1, count - at);
    System.arraycopy(offsets, at, offsets, at + 1, count - at);
    System.arraycopy(lengths, at, lengths, at + 1, count - at);
    arena.putBytes(used, buf, offset, length);
    seqs[at] = seq;
    offsets[at] = used;
    lengths[at] = length;
    used += length;
    count++;
    return true;
  }

  boolean isEmpty() {
    return count == 0;
  }

  int size() {
    return count;
  }

  /** Lowest held sequence number, or -1. */
  int firstSeq() {
    return count == 0 ? -1 : seqs[0];
  }

  /** Copies the first held message into {@code out} at 0, removes it, returns its length. */
  int takeFirst(Bytes out) {
    int len = lengths[0];
    out.putBytes(0, arena, offsets[0], len);
    dropFirst();
    return len;
  }

  void dropFirst() {
    count--;
    System.arraycopy(seqs, 1, seqs, 0, count);
    System.arraycopy(offsets, 1, offsets, 0, count);
    System.arraycopy(lengths, 1, lengths, 0, count);
    if (count == 0) {
      used = 0;
    }
  }

  void clear() {
    count = 0;
    used = 0;
  }
}
