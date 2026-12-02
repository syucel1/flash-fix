package io.turingfix.session;

import io.turingfix.core.buffer.Bytes;

/**
 * Sequence numbers and sent messages, so a ResendRequest can be answered. The in-memory version
 * is below; file and memory-mapped stores come with persistence (M6).
 */
public interface MessageStore {

  /** Called for every stored message between {@code from} and {@code to}, in order. */
  @FunctionalInterface
  interface Visitor {
    void onMessage(int seqNum, Bytes buffer, int offset, int length);
  }

  int nextSenderSeqNum();

  int nextTargetSeqNum();

  void setNextSenderSeqNum(int seq);

  void setNextTargetSeqNum(int seq);

  /** Keeps a copy of an outgoing message under its MsgSeqNum. */
  void store(int seqNum, Bytes buffer, int offset, int length);

  /** Visits stored messages with {@code from <= seq <= to}; missing numbers are skipped. */
  void get(int from, int to, Visitor visitor);

  /** Back to 1/1 and nothing stored (ResetSeqNumFlag, end of day). */
  void reset();
}
