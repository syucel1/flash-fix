package io.turingfix.observability.recording;

import io.turingfix.core.buffer.Bytes;
import java.nio.charset.StandardCharsets;

/** Flyweight over one event in a recording; valid only inside the reader's callback. */
public final class RecordedEvent {

  private Bytes buffer;
  private int offset;
  private EventType type;
  private int typeCode;
  private long segment;

  void wrap(Bytes buffer, int offset, int typeCode, long segment) {
    this.buffer = buffer;
    this.offset = offset;
    this.typeCode = typeCode;
    this.type = EventType.of(typeCode);
    this.segment = segment;
  }

  /** Null for event types newer than this reader. */
  public EventType type() {
    return type;
  }

  public int typeCode() {
    return typeCode;
  }

  public long timestampNanos() {
    return buffer.getLongLE(offset + EventLayout.TIMESTAMP);
  }

  public int session() {
    return buffer.getIntLE(offset + EventLayout.SESSION);
  }

  /** MsgSeqNum for messages and rejects, the new state for state changes, received seq for gaps. */
  public int a() {
    return buffer.getIntLE(offset + EventLayout.A);
  }

  /** Expected seq for gaps; reason and ref tag packed for rejects (see {@link #rejectReason()}). */
  public long b() {
    return buffer.getLongLE(offset + EventLayout.B);
  }

  public int rejectReason() {
    return (int) (b() >>> 32);
  }

  public int rejectRefTag() {
    return (int) b();
  }

  public boolean truncated() {
    return (buffer.getIntLE(offset + EventLayout.FLAGS) & EventLayout.TRUNCATED) != 0;
  }

  public int payloadLength() {
    return buffer.getIntLE(offset + EventLayout.PAYLOAD_LENGTH);
  }

  public int payloadOffset() {
    return offset + EventLayout.HEADER;
  }

  public Bytes buffer() {
    return buffer;
  }

  /** Segment the event came from. */
  public long segment() {
    return segment;
  }

  /** Payload as text (SOH shown as '|'). Allocates; for tools. */
  public String payloadText() {
    byte[] raw = buffer.toByteArray(payloadOffset(), payloadLength());
    for (int i = 0; i < raw.length; i++) {
      if (raw[i] == 1) {
        raw[i] = '|';
      }
    }
    return new String(raw, StandardCharsets.ISO_8859_1);
  }
}
