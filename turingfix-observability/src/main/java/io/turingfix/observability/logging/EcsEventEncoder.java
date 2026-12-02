package io.turingfix.observability.logging;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.runtime.SessionRejectReason;

/**
 * ECS lines for things that happen to sessions rather than messages: state changes, rejects,
 * sequence gaps, errors and free-form marks. Dataset {@code turingfix.events}, with
 * {@code log.level} set so Kibana can colour them.
 */
@HotPath
public final class EcsEventEncoder {

  public static final String DATASET = "turingfix.events";

  /** ECS log levels. */
  public enum Level {
    DEBUG("debug"),
    INFO("info"),
    WARN("warn"),
    ERROR("error");

    private final String ecs;

    Level(String ecs) {
      this.ecs = ecs;
    }

    public String ecs() {
      return ecs;
    }
  }

  private final JsonWriter json;
  private final String serviceName;
  private final String nodeName;

  public EcsEventEncoder(int maxDocument, String serviceName, String nodeName) {
    this.json = new JsonWriter(maxDocument);
    this.serviceName = serviceName;
    this.nodeName = nodeName;
  }

  public Bytes buffer() {
    return json.buffer();
  }

  /** Session moved to {@code state} (e.g. "logged_on"); returns the line length. */
  public int sessionState(long epochNanos, CharSequence session, CharSequence state, CharSequence text) {
    JsonWriter w = start(epochNanos, Level.INFO, "session-state");
    w.name("fix").beginObject().name("session").string(session).name("state").string(state).endObject();
    return finish(w, text);
  }

  /** A Reject(3) we sent or received. */
  public int reject(long epochNanos, CharSequence session, long seqNum, int reason, int refTag, CharSequence text) {
    JsonWriter w = start(epochNanos, Level.WARN, "reject");
    w.name("fix").beginObject().name("session").string(session).name("msg_seq_num").number(seqNum)
        .name("reject").beginObject()
        .name("reason_code").number(reason)
        .name("reason").string(SessionRejectReason.text(reason))
        .name("ref_tag").number(refTag)
        .endObject()
        .endObject();
    w.name("event.outcome").string("failure");
    return finish(w, text);
  }

  /** Received a sequence number above the expected one. */
  public int sequenceGap(long epochNanos, CharSequence session, long expected, long received) {
    JsonWriter w = start(epochNanos, Level.WARN, "sequence-gap");
    w.name("fix").beginObject().name("session").string(session)
        .name("expected_seq_num").number(expected)
        .name("msg_seq_num").number(received)
        .endObject();
    w.name("message").beginString().append("sequence gap: expected ").appendNumber(expected)
        .append(", received ").appendNumber(received).endString();
    w.endObject().newline();
    return w.length();
  }

  public int error(long epochNanos, CharSequence session, CharSequence errorType, CharSequence text) {
    JsonWriter w = start(epochNanos, Level.ERROR, "error");
    w.name("fix").beginObject().name("session").string(session).endObject();
    w.name("error").beginObject().name("type").string(errorType).name("message").string(text).endObject();
    return finish(w, text);
  }

  public int mark(long epochNanos, Level level, CharSequence session, CharSequence text) {
    JsonWriter w = start(epochNanos, level, "mark");
    if (session != null) {
      w.name("fix").beginObject().name("session").string(session).endObject();
    }
    return finish(w, text);
  }

  private JsonWriter start(long epochNanos, Level level, String action) {
    JsonWriter w = json.reset();
    w.beginObject();
    w.name("@timestamp").timestamp(epochNanos);
    w.name("ecs").beginObject().name("version").string(EcsMessageEncoder.ECS_VERSION).endObject();
    w.name("log").beginObject().name("level").string(level.ecs()).name("logger").string("turingfix.session").endObject();
    w.name("event.kind").string("event");
    w.name("event.dataset").string(DATASET);
    w.name("event.action").string(action);
    w.name("service").beginObject().name("name").string(serviceName)
        .name("node").beginObject().name("name").string(nodeName).endObject()
        .endObject();
    return w;
  }

  private static int finish(JsonWriter w, CharSequence text) {
    w.name("message").string(text == null ? "" : text);
    w.endObject().newline();
    return w.length();
  }
}
