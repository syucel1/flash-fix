package io.turingfix.observability.recording;

/** What a recorded event is. The code is stored in the file; never renumber these. */
public enum EventType {
  MESSAGE_IN(1, "IN"),
  MESSAGE_OUT(2, "OUT"),
  SESSION_STATE(3, "STATE"),
  REJECT(4, "REJECT"),
  GARBLED(5, "GARBLED"),
  ERROR(6, "ERROR"),
  MARK(7, "MARK"),
  SEQUENCE_GAP(8, "GAP");

  private static final EventType[] BY_CODE = new EventType[16];

  static {
    for (EventType t : values()) {
      BY_CODE[t.code] = t;
    }
  }

  private final int code;
  private final String shortName;

  EventType(int code, String shortName) {
    this.code = code;
    this.shortName = shortName;
  }

  public int code() {
    return code;
  }

  /** Column label in dumps: IN, OUT, STATE, ... */
  public String shortName() {
    return shortName;
  }

  /** The type for a stored code, or null for codes this version doesn't know. */
  public static EventType of(int code) {
    return code > 0 && code < BY_CODE.length ? BY_CODE[code] : null;
  }

  /** True when the payload is a FIX message (or a piece of one). */
  public boolean carriesFix() {
    return this == MESSAGE_IN || this == MESSAGE_OUT || this == GARBLED;
  }
}
