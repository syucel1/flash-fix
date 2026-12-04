package io.flashfix.core.ring;

import io.flashfix.core.buffer.Bytes;

/** Callback for records read from a ring. The bytes are only valid during the call. */
@FunctionalInterface
public interface RecordHandler {
  void onRecord(int msgType, Bytes buffer, int offset, int length);
}
