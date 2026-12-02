package io.turingfix.core.ring;

import io.turingfix.core.buffer.Bytes;

/** Callback for records read from a ring. The bytes are only valid during the call. */
@FunctionalInterface
public interface RecordHandler {
  void onRecord(int msgType, Bytes buffer, int offset, int length);
}
