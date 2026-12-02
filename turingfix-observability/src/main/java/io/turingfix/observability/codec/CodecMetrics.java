package io.turingfix.observability.codec;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.runtime.SessionRejectReason;
import io.turingfix.observability.metrics.Counter;
import io.turingfix.observability.metrics.Histogram;
import io.turingfix.observability.metrics.MetricRegistry;
import java.nio.charset.StandardCharsets;

/**
 * The codec's metrics for one connection, all registered up front so recording is a few atomic
 * adds and no lookups:
 *
 * <ul>
 *   <li>{@code fix_messages_total{direction}} and {@code fix_bytes_total{direction}}
 *   <li>{@code fix_garbled_total}, {@code fix_oversize_total}, {@code fix_tokenize_errors_total}
 *   <li>{@code fix_rejects_total{reason}} - one series per SessionRejectReason
 *   <li>{@code fix_decode_latency_seconds{msg_type}} - tokenize + validate, per tracked MsgType,
 *       everything else under {@code msg_type="other"}
 * </ul>
 *
 * All series carry a {@code session} label.
 */
@HotPath
public final class CodecMetrics {

  /** MsgTypes that get their own latency series by default. */
  public static final String[] DEFAULT_TRACKED = {"0", "1", "A", "5", "D", "F", "G", "8", "9", "W", "X", "V", "3", "j"};

  private static final int MAX_REASON = 19; // 0..18, plus OTHER

  private final Counter messagesIn;
  private final Counter messagesOut;
  private final Counter bytesIn;
  private final Counter bytesOut;
  private final Counter garbled;
  private final Counter oversize;
  private final Counter tokenizeErrors;
  private final Counter[] rejects = new Counter[MAX_REASON + 1];
  private final byte[][] trackedTypes;
  private final Histogram[] latency; // parallel to trackedTypes, last one is "other"

  public CodecMetrics(MetricRegistry registry, String session) {
    this(registry, session, DEFAULT_TRACKED);
  }

  public CodecMetrics(MetricRegistry registry, String session, String... trackedMsgTypes) {
    messagesIn = registry.counter("fix_messages_total", "FIX messages by direction", "session", session, "direction", "in");
    messagesOut = registry.counter("fix_messages_total", "FIX messages by direction", "session", session, "direction", "out");
    bytesIn = registry.counter("fix_bytes_total", "FIX bytes by direction", "session", session, "direction", "in");
    bytesOut = registry.counter("fix_bytes_total", "FIX bytes by direction", "session", session, "direction", "out");
    garbled = registry.counter("fix_garbled_total", "Inbound data dropped as garbled", "session", session);
    oversize = registry.counter("fix_oversize_total", "Inbound messages over the size limit", "session", session);
    tokenizeErrors = registry.counter("fix_tokenize_errors_total", "Framed messages that could not be split into fields", "session", session);
    for (int r = 0; r < MAX_REASON; r++) {
      rejects[r] = registry.counter("fix_rejects_total", "Validation failures by SessionRejectReason", "session", session, "reason", Integer.toString(r));
    }
    rejects[MAX_REASON] =
        registry.counter("fix_rejects_total", "Validation failures by SessionRejectReason", "session", session, "reason", Integer.toString(SessionRejectReason.OTHER));
    trackedTypes = new byte[trackedMsgTypes.length][];
    latency = new Histogram[trackedMsgTypes.length + 1];
    for (int i = 0; i < trackedMsgTypes.length; i++) {
      trackedTypes[i] = trackedMsgTypes[i].getBytes(StandardCharsets.US_ASCII);
      latency[i] = registry.latency("fix_decode_latency_seconds", "Tokenize and validate time", "session", session, "msg_type", trackedMsgTypes[i]);
    }
    latency[trackedMsgTypes.length] =
        registry.latency("fix_decode_latency_seconds", "Tokenize and validate time", "session", session, "msg_type", "other");
  }

  public void onReceived(int length) {
    messagesIn.inc();
    bytesIn.add(length);
  }

  public void onSent(int length) {
    messagesOut.inc();
    bytesOut.add(length);
  }

  /** A framer result: garbled or too large. */
  public void onFramingError(int status, int bytesDropped) {
    if (status == Status.MESSAGE_TOO_LARGE) {
      oversize.inc();
    } else {
      garbled.inc();
    }
    bytesIn.add(bytesDropped);
  }

  public void onTokenizeError() {
    tokenizeErrors.inc();
  }

  public void onReject(int sessionRejectReason) {
    rejects[sessionRejectReason >= 0 && sessionRejectReason < MAX_REASON ? sessionRejectReason : MAX_REASON].inc();
  }

  /** Decode latency for the MsgType at {@code [offset, offset + length)} in {@code buf}. */
  public void onDecoded(Bytes buf, int offset, int length, long nanos) {
    latency[slot(buf, offset, length)].record(nanos);
  }

  private int slot(Bytes buf, int offset, int length) {
    for (int i = 0; i < trackedTypes.length; i++) {
      byte[] t = trackedTypes[i];
      if (t.length == length && matches(t, buf, offset)) {
        return i;
      }
    }
    return trackedTypes.length;
  }

  private static boolean matches(byte[] t, Bytes buf, int offset) {
    for (int i = 0; i < t.length; i++) {
      if (t[i] != buf.getByte(offset + i)) {
        return false;
      }
    }
    return true;
  }

  public long received() {
    return messagesIn.get();
  }

  public long sent() {
    return messagesOut.get();
  }

  public long garbled() {
    return garbled.get();
  }

  public long rejects(int reason) {
    return rejects[reason >= 0 && reason < MAX_REASON ? reason : MAX_REASON].get();
  }

  /** The latency histogram for a MsgType, or the "other" one. Mostly for tests and reports. */
  public Histogram latency(String msgType) {
    byte[] t = msgType.getBytes(StandardCharsets.US_ASCII);
    for (int i = 0; i < trackedTypes.length; i++) {
      if (java.util.Arrays.equals(trackedTypes[i], t)) {
        return latency[i];
      }
    }
    return latency[trackedTypes.length];
  }
}
