package io.turingfix.observability.recording;

/**
 * Binary layout of one event, little-endian, shared by the recorder (in the ring), the writer
 * and the reader (in files):
 *
 * <pre>
 *  0  long  timestamp, epoch nanos
 *  8  int   session id
 * 12  int   a      MsgSeqNum, new state, reject reason ...
 * 16  long  b      second value: ref tag, expected seq num, latency ...
 * 24  int   flags  {@link #TRUNCATED}
 * 28  int   payload length
 * 32  ...   payload: the FIX message, or UTF-8 text
 * </pre>
 */
final class EventLayout {

  static final int TIMESTAMP = 0;
  static final int SESSION = 8;
  static final int A = 12;
  static final int B = 16;
  static final int FLAGS = 24;
  static final int PAYLOAD_LENGTH = 28;
  static final int HEADER = 32;

  /** The payload was cut to fit the recorder's limit. */
  static final int TRUNCATED = 1;

  private EventLayout() {}
}
