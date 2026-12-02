package io.turingfix.core;

/**
 * Status codes returned by hot-path methods instead of throwing.
 *
 * <p>Convention: {@code >= 0} means success (often a count or value), negative means failure. A
 * code packs a category in bits 8..15 so callers can switch on {@link #category(int)} without
 * listing every code. Keep the numbers stable, they show up in logs.
 */
public final class Status {

  public static final int OK = 0;

  // categories
  public static final int CAT_GENERAL = 1;
  public static final int CAT_PARSE = 2;
  public static final int CAT_CAPACITY = 3;
  public static final int CAT_SESSION = 4;
  public static final int CAT_IO = 5;

  // general
  public static final int ILLEGAL_STATE = code(CAT_GENERAL, 1);
  public static final int NOT_SUPPORTED = code(CAT_GENERAL, 2);

  // parsing
  public static final int INVALID_NUMBER = code(CAT_PARSE, 1);
  public static final int NUMBER_OVERFLOW = code(CAT_PARSE, 2);
  public static final int INVALID_DECIMAL = code(CAT_PARSE, 3);
  public static final int INVALID_TIMESTAMP = code(CAT_PARSE, 4);
  public static final int GARBLED = code(CAT_PARSE, 5);
  public static final int INVALID_TAG = code(CAT_PARSE, 6);
  public static final int MALFORMED_FIELD = code(CAT_PARSE, 7);
  public static final int TOO_MANY_FIELDS = code(CAT_PARSE, 8);
  public static final int INVALID_DATA_LENGTH = code(CAT_PARSE, 9);
  public static final int FIELD_NOT_FOUND = code(CAT_PARSE, 10);
  public static final int INCORRECT_FORMAT = code(CAT_PARSE, 11);

  // capacity
  public static final int BACKPRESSURE = code(CAT_CAPACITY, 1);
  public static final int BUFFER_TOO_SMALL = code(CAT_CAPACITY, 2);
  public static final int POOL_EXHAUSTED = code(CAT_CAPACITY, 3);
  public static final int MESSAGE_TOO_LARGE = code(CAT_CAPACITY, 4);

  // session (filled in properly in M4)
  public static final int NOT_LOGGED_ON = code(CAT_SESSION, 1);

  // io
  public static final int DISCONNECTED = code(CAT_IO, 1);

  private Status() {}

  private static int code(int category, int detail) {
    return -((category << 8) | detail);
  }

  public static boolean isError(int status) {
    return status < 0;
  }

  public static int category(int status) {
    return status < 0 ? ((-status) >>> 8) & 0xFF : 0;
  }

  /** Human readable name, for logs. Returns constants, so it doesn't allocate. */
  public static String describe(int status) {
    if (status >= 0) {
      return "OK";
    }
    if (status == ILLEGAL_STATE) return "ILLEGAL_STATE";
    if (status == NOT_SUPPORTED) return "NOT_SUPPORTED";
    if (status == INVALID_NUMBER) return "INVALID_NUMBER";
    if (status == NUMBER_OVERFLOW) return "NUMBER_OVERFLOW";
    if (status == INVALID_DECIMAL) return "INVALID_DECIMAL";
    if (status == INVALID_TIMESTAMP) return "INVALID_TIMESTAMP";
    if (status == GARBLED) return "GARBLED";
    if (status == INVALID_TAG) return "INVALID_TAG";
    if (status == MALFORMED_FIELD) return "MALFORMED_FIELD";
    if (status == TOO_MANY_FIELDS) return "TOO_MANY_FIELDS";
    if (status == INVALID_DATA_LENGTH) return "INVALID_DATA_LENGTH";
    if (status == FIELD_NOT_FOUND) return "FIELD_NOT_FOUND";
    if (status == INCORRECT_FORMAT) return "INCORRECT_FORMAT";
    if (status == BACKPRESSURE) return "BACKPRESSURE";
    if (status == BUFFER_TOO_SMALL) return "BUFFER_TOO_SMALL";
    if (status == POOL_EXHAUSTED) return "POOL_EXHAUSTED";
    if (status == MESSAGE_TOO_LARGE) return "MESSAGE_TOO_LARGE";
    if (status == NOT_LOGGED_ON) return "NOT_LOGGED_ON";
    if (status == DISCONNECTED) return "DISCONNECTED";
    return "UNKNOWN";
  }
}
