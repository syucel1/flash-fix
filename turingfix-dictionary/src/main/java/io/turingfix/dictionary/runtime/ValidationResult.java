package io.turingfix.dictionary.runtime;

/**
 * Outcome of {@link Validator#validate}: OK, or the first problem as a SessionRejectReason with
 * the offending tag - exactly what a Reject(3) needs. Reused across messages.
 */
public final class ValidationResult {

  private int reason = -1;
  private int refTag;
  private int field = -1;

  void reset() {
    reason = -1;
    refTag = 0;
    field = -1;
  }

  void fail(int reason, int refTag, int field) {
    if (this.reason < 0) {
      this.reason = reason;
      this.refTag = refTag;
      this.field = field;
    }
  }

  public boolean ok() {
    return reason < 0;
  }

  /** SessionRejectReason(373), or -1 when valid. */
  public int reason() {
    return reason;
  }

  /** RefTagID(371): the tag at fault, 0 if there isn't one. */
  public int refTag() {
    return refTag;
  }

  /** Field index of the problem in the message, or -1 (e.g. for a missing tag). */
  public int field() {
    return field;
  }

  /** "Required tag missing, field=55". Allocates - for logs and Reject text only. */
  public String describe() {
    if (ok()) {
      return "OK";
    }
    return SessionRejectReason.text(reason) + (refTag > 0 ? ", field=" + refTag : "");
  }

  @Override
  public String toString() {
    return describe();
  }
}
