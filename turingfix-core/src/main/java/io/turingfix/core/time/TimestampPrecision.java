package io.turingfix.core.time;

/** Sub-second digits in UTCTimestamp fields, matching QuickFIX/J's TimeStampPrecision values. */
public enum TimestampPrecision {
  SECONDS(0),
  MILLIS(3),
  MICROS(6),
  NANOS(9);

  private final int digits;

  TimestampPrecision(int digits) {
    this.digits = digits;
  }

  public int digits() {
    return digits;
  }

  /** Length of "YYYYMMDD-HH:MM:SS[.fff...]" at this precision. */
  public int length() {
    return digits == 0 ? 17 : 18 + digits;
  }
}
