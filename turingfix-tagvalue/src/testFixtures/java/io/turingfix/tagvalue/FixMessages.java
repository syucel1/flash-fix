package io.turingfix.tagvalue;

import io.turingfix.core.buffer.Bytes;
import java.nio.charset.StandardCharsets;

/**
 * Builds wire-format messages for tests from readable text. Fields are separated by '|' and the
 * BeginString, BodyLength and CheckSum are filled in for you:
 *
 * <pre>{@code FixMessages.build("FIX.4.4", "35=0|34=12|49=A|56=B|52=20261201-10:00:00")}</pre>
 */
public final class FixMessages {

  private FixMessages() {}

  public static String build(String beginString, String body) {
    String b = body.endsWith("|") ? body : body + "|";
    b = b.replace('|', '\u0001');
    String head = "8=" + beginString + "\u00019=" + b.getBytes(StandardCharsets.ISO_8859_1).length + "\u0001";
    String noTrailer = head + b;
    int sum = 0;
    for (byte x : noTrailer.getBytes(StandardCharsets.ISO_8859_1)) {
      sum += x & 0xFF;
    }
    return noTrailer + "10=" + String.format("%03d", sum & 0xFF) + "\u0001";
  }

  public static Bytes bytes(String wire) {
    return Bytes.wrap(wire.getBytes(StandardCharsets.ISO_8859_1));
  }

  /** Copies into direct memory with some slack, the way a receive buffer would look. */
  public static Bytes direct(String wire, int capacity) {
    byte[] raw = wire.getBytes(StandardCharsets.ISO_8859_1);
    Bytes b = Bytes.allocateDirect(Math.max(capacity, raw.length));
    b.putBytes(0, raw);
    return b;
  }

  /** Wire text with SOH shown as '|', for assertions. */
  public static String readable(Bytes bytes, int offset, int length) {
    return new String(bytes.toByteArray(offset, length), StandardCharsets.ISO_8859_1)
        .replace('\u0001', '|');
  }

  public static String readable(String wire) {
    return wire.replace('\u0001', '|');
  }
}
