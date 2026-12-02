package io.turingfix.core;

/**
 * Extra detail for the last error, owned by whoever owns the thread (usually a shard or a
 * connection). Reused, never allocated per error.
 */
public final class ErrorInfo {

  public ErrorInfo() {}

  private int status;
  private int tag;
  private int offset;

  public ErrorInfo set(int status, int tag, int offset) {
    this.status = status;
    this.tag = tag;
    this.offset = offset;
    return this;
  }

  public void clear() {
    status = Status.OK;
    tag = 0;
    offset = 0;
  }

  public int status() {
    return status;
  }

  /** Offending FIX tag, or 0 if not applicable. */
  public int tag() {
    return tag;
  }

  /** Offset in the input where the problem was found, or 0. */
  public int offset() {
    return offset;
  }

  @Override
  public String toString() {
    return Status.describe(status) + " tag=" + tag + " offset=" + offset;
  }
}
