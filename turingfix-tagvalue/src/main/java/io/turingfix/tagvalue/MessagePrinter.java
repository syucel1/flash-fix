package io.turingfix.tagvalue;

import io.turingfix.core.buffer.Bytes;
import java.util.function.IntFunction;

/**
 * Human-readable dump of a tokenized message, for logs, tools and test failures. Allocates; keep
 * it off the hot path.
 *
 * <pre>
 * 8=FIX.4.4 | 9=65 | 35(MsgType)=D | ...
 * </pre>
 */
public final class MessagePrinter {

  private final IntFunction<String> tagNames;
  private final String separator;
  private final DataFieldTags dataTags;

  /** Tags only, '|' between fields. */
  public MessagePrinter() {
    this(tag -> null, " | ", DataFieldTags.defaults());
  }

  /**
   * @param tagNames returns a name for a tag, or null; until dictionaries land this is whatever
   *     the caller has to hand
   * @param separator printed between fields
   * @param dataTags values of these tags are printed as hex, since they can be binary
   */
  public MessagePrinter(IntFunction<String> tagNames, String separator, DataFieldTags dataTags) {
    this.tagNames = tagNames;
    this.separator = separator;
    this.dataTags = dataTags;
  }

  public String print(Bytes buffer, FieldIndex fields) {
    StringBuilder sb = new StringBuilder(fields.count * 12);
    print(buffer, fields, sb);
    return sb.toString();
  }

  public void print(Bytes buffer, FieldIndex fields, StringBuilder sb) {
    for (int i = 0; i < fields.count; i++) {
      if (i > 0) {
        sb.append(separator);
      }
      int tag = fields.tags[i];
      sb.append(tag);
      String name = tagNames.apply(tag);
      if (name != null) {
        sb.append('(').append(name).append(')');
      }
      sb.append('=');
      int from = fields.offsets[i];
      int len = fields.lengths[i];
      if (i > 0 && dataTags.dataTagFor(fields.tags[i - 1]) == tag) {
        appendHex(buffer, from, len, sb);
      } else {
        appendText(buffer, from, len, sb);
      }
    }
  }

  /** Raw bytes with SOH shown as '|'. Works on anything, including garbled input. */
  public static String raw(Bytes buffer, int offset, int length) {
    StringBuilder sb = new StringBuilder(length);
    for (int i = offset; i < offset + length; i++) {
      int b = buffer.getUnsignedByte(i);
      if (b == 1) {
        sb.append('|');
      } else if (b < 0x20 || b > 0x7E) {
        appendEscaped(b, sb);
      } else {
        sb.append((char) b);
      }
    }
    return sb.toString();
  }

  private static void appendText(Bytes buffer, int from, int len, StringBuilder sb) {
    for (int i = from; i < from + len; i++) {
      int b = buffer.getUnsignedByte(i);
      if (b < 0x20 || b > 0x7E) {
        appendEscaped(b, sb);
      } else {
        sb.append((char) b);
      }
    }
  }

  private static void appendHex(Bytes buffer, int from, int len, StringBuilder sb) {
    sb.append("0x");
    for (int i = from; i < from + len; i++) {
      int b = buffer.getUnsignedByte(i);
      sb.append(Character.forDigit(b >>> 4, 16)).append(Character.forDigit(b & 0xF, 16));
    }
  }

  private static void appendEscaped(int b, StringBuilder sb) {
    sb.append("\\x").append(Character.forDigit(b >>> 4, 16)).append(Character.forDigit(b & 0xF, 16));
  }
}
