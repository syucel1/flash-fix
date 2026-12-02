package io.turingfix.observability.recording;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.time.EpochClock;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Producer side of the flight recorder. Builds an event in its own scratch buffer and offers it
 * to a {@link ManyToOneRing} drained by a {@link RecordingWriter}. Never blocks and never
 * allocates: if the ring is full the event is counted as dropped and the caller carries on -
 * recording must not slow trading down.
 *
 * <p>One recorder per producing thread (each has its own scratch buffer); any number of them
 * can share a ring.
 */
@HotPath
public final class EventRecorder {

  private final ManyToOneRing ring;
  private final EpochClock clock;
  private final Bytes scratch;
  private final int maxPayload;
  private final AtomicLong recorded = new AtomicLong();
  private final AtomicLong dropped = new AtomicLong();

  /**
   * @param maxPayload longer payloads are cut to this many bytes and flagged as truncated; also
   *     capped by what fits in one ring record
   */
  public EventRecorder(ManyToOneRing ring, EpochClock clock, int maxPayload) {
    this.ring = ring;
    this.clock = clock;
    this.maxPayload = Math.min(maxPayload, ring.maxPayloadLength() - EventLayout.HEADER);
    if (this.maxPayload <= 0) {
      throw new IllegalArgumentException("ring too small for any event");
    }
    this.scratch = Bytes.allocateDirect(EventLayout.HEADER + this.maxPayload);
  }

  public boolean messageIn(int session, int seqNum, Bytes buf, int offset, int length) {
    return record(EventType.MESSAGE_IN, session, seqNum, 0, buf, offset, length);
  }

  public boolean messageOut(int session, int seqNum, Bytes buf, int offset, int length) {
    return record(EventType.MESSAGE_OUT, session, seqNum, 0, buf, offset, length);
  }

  public boolean garbled(int session, Bytes buf, int offset, int length) {
    return record(EventType.GARBLED, session, 0, 0, buf, offset, length);
  }

  public boolean reject(int session, int seqNum, int reason, int refTag, CharSequence text) {
    return recordText(EventType.REJECT, session, seqNum, ((long) reason << 32) | (refTag & 0xFFFF_FFFFL), text);
  }

  public boolean sessionState(int session, int state, CharSequence description) {
    return recordText(EventType.SESSION_STATE, session, state, 0, description);
  }

  public boolean sequenceGap(int session, int expected, int received) {
    return recordText(EventType.SEQUENCE_GAP, session, received, expected, null);
  }

  public boolean error(int session, CharSequence text) {
    return recordText(EventType.ERROR, session, 0, 0, text);
  }

  /** A free-form note, e.g. "market open" or a test step; shows up in dumps and Kibana. */
  public boolean mark(int session, CharSequence text) {
    return recordText(EventType.MARK, session, 0, 0, text);
  }

  private boolean record(EventType type, int session, int a, long b, Bytes buf, int offset, int length) {
    int n = Math.min(length, maxPayload);
    header(session, a, b, length > n ? EventLayout.TRUNCATED : 0, n);
    scratch.putBytes(EventLayout.HEADER, buf, offset, n);
    return offer(type, n);
  }

  // text is written as ASCII; anything outside 0x20-0x7E becomes '?', so payloads stay printable
  private boolean recordText(EventType type, int session, int a, long b, CharSequence text) {
    int len = text == null ? 0 : text.length();
    int n = Math.min(len, maxPayload);
    header(session, a, b, len > n ? EventLayout.TRUNCATED : 0, n);
    for (int i = 0; i < n; i++) {
      char c = text.charAt(i);
      scratch.putByte(EventLayout.HEADER + i, (byte) (c >= 0x20 && c < 0x7F ? c : '?'));
    }
    return offer(type, n);
  }

  private void header(int session, int a, long b, int flags, int payload) {
    scratch.putLongLE(EventLayout.TIMESTAMP, clock.epochNanos());
    scratch.putIntLE(EventLayout.SESSION, session);
    scratch.putIntLE(EventLayout.A, a);
    scratch.putLongLE(EventLayout.B, b);
    scratch.putIntLE(EventLayout.FLAGS, flags);
    scratch.putIntLE(EventLayout.PAYLOAD_LENGTH, payload);
  }

  private boolean offer(EventType type, int payload) {
    if (ring.write(type.code(), scratch, 0, EventLayout.HEADER + payload)) {
      recorded.incrementAndGet();
      return true;
    }
    dropped.incrementAndGet();
    return false;
  }

  public long recorded() {
    return recorded.get();
  }

  /** Events lost because the writer fell behind. Should stay at zero; alert if it doesn't. */
  public long dropped() {
    return dropped.get();
  }
}
