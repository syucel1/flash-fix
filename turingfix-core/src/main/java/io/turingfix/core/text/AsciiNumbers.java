package io.turingfix.core.text;

import io.turingfix.core.HotPath;

/** Small helpers for writing numbers as ASCII without going through String. */
@HotPath
public final class AsciiNumbers {

  private AsciiNumbers() {}

  /** Number of decimal digits in a non-negative value (0 has one digit). */
  public static int digitCount(long value) {
    if (value < 10) return 1;
    if (value < 100) return 2;
    if (value < 1_000) return 3;
    if (value < 10_000) return 4;
    if (value < 100_000) return 5;
    if (value < 1_000_000) return 6;
    if (value < 10_000_000) return 7;
    if (value < 100_000_000) return 8;
    if (value < 1_000_000_000) return 9;
    // rare in FIX, keep it simple
    int n = 10;
    long v = value / 10_000_000_000L;
    while (v > 0) {
      n++;
      v /= 10;
    }
    return n;
  }
}
