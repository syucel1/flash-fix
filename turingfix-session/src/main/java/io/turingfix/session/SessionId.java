package io.turingfix.session;

import java.util.Objects;

/**
 * Identifies a session from our side: BeginString plus our and their CompIDs. Written the way
 * QuickFIX does it, {@code FIX.4.4:SENDER->TARGET}, which is also what logs and metrics use.
 */
public record SessionId(String beginString, String senderCompId, String targetCompId) {

  public SessionId {
    Objects.requireNonNull(beginString, "beginString");
    Objects.requireNonNull(senderCompId, "senderCompId");
    Objects.requireNonNull(targetCompId, "targetCompId");
    if (senderCompId.isEmpty() || targetCompId.isEmpty()) {
      throw new IllegalArgumentException("CompIDs must not be empty");
    }
  }

  /** The same session seen from the other side. */
  public SessionId reverse() {
    return new SessionId(beginString, targetCompId, senderCompId);
  }

  /** Parses "FIX.4.4:SENDER->TARGET". */
  public static SessionId parse(String s) {
    int colon = s.indexOf(':');
    int arrow = s.indexOf("->", colon + 1);
    if (colon <= 0 || arrow < 0) {
      throw new IllegalArgumentException("expected BEGINSTRING:SENDER->TARGET, got " + s);
    }
    return new SessionId(s.substring(0, colon), s.substring(colon + 1, arrow), s.substring(arrow + 2));
  }

  @Override
  public String toString() {
    return beginString + ":" + senderCompId + "->" + targetCompId;
  }
}
