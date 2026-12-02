package io.turingfix.observability.logging;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.time.TimestampFormatter;
import io.turingfix.core.time.TimestampPrecision;

/**
 * Streaming JSON into a {@link Bytes} buffer, one document at a time, without allocating. Takes
 * care of commas and nesting; the caller takes care of calling things in a sensible order.
 *
 * <pre>{@code
 * w.reset().beginObject()
 *     .name("@timestamp").timestamp(nanos)
 *     .name("fix").beginObject().name("msg_type").string("D").endObject()
 *  .endObject().newline();
 * }</pre>
 *
 * Text is written as-is for printable ASCII and escaped per RFC 8259 otherwise. Bytes above 0x7F
 * are treated as ISO-8859-1 and written as UTF-8, which is what FIX text fields usually are.
 */
@HotPath
public final class JsonWriter {

  private static final int MAX_DEPTH = 32;
  private static final byte[] HEX = "0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

  private final Bytes out;
  private final boolean[] needsComma = new boolean[MAX_DEPTH];
  private final TimestampFormatter timestamps = new TimestampFormatter();
  private final Bytes scratch = Bytes.allocate(32);
  private int depth;
  private int position;
  private boolean afterName;

  public JsonWriter(Bytes out) {
    this.out = out;
  }

  public JsonWriter(int capacity) {
    this(Bytes.allocateDirect(capacity));
  }

  public JsonWriter reset() {
    position = 0;
    depth = 0;
    afterName = false;
    needsComma[0] = false;
    return this;
  }

  public Bytes buffer() {
    return out;
  }

  public int length() {
    return position;
  }

  public JsonWriter beginObject() {
    value();
    put('{');
    push();
    return this;
  }

  public JsonWriter endObject() {
    pop();
    put('}');
    return this;
  }

  public JsonWriter beginArray() {
    value();
    put('[');
    push();
    return this;
  }

  public JsonWriter endArray() {
    pop();
    put(']');
    return this;
  }

  /** Object key. Keys are trusted (our own field names) but escaped anyway. */
  public JsonWriter name(CharSequence key) {
    if (needsComma[depth]) {
      put(',');
    }
    needsComma[depth] = true;
    put('"');
    escape(key);
    put('"');
    put(':');
    afterName = true;
    return this;
  }

  /** Object key from a number, e.g. a FIX tag: {@code "55":}. */
  public JsonWriter name(int key) {
    if (needsComma[depth]) {
      put(',');
    }
    needsComma[depth] = true;
    put('"');
    ensure(11);
    position += AsciiLongs.put(out, position, key);
    put('"');
    put(':');
    afterName = true;
    return this;
  }

  public JsonWriter string(CharSequence s) {
    if (s == null) {
      return nullValue();
    }
    value();
    put('"');
    escape(s);
    put('"');
    return this;
  }

  /** A string from raw bytes; SOH can be shown as '|' for FIX messages. */
  public JsonWriter string(Bytes src, int offset, int length, boolean sohAsPipe) {
    value();
    put('"');
    for (int i = offset; i < offset + length; i++) {
      int b = src.getByte(i) & 0xFF;
      if (b == 1 && sohAsPipe) {
        put('|');
      } else {
        escapeByte(b);
      }
    }
    put('"');
    return this;
  }

  /** Starts a string value built from several pieces; finish with {@link #endString()}. */
  public JsonWriter beginString() {
    value();
    put('"');
    return this;
  }

  /** Appends to the open string. */
  public JsonWriter append(CharSequence s) {
    escape(s);
    return this;
  }

  /** Appends raw bytes to the open string. */
  public JsonWriter append(Bytes src, int offset, int length) {
    for (int i = offset; i < offset + length; i++) {
      escapeByte(src.getByte(i) & 0xFF);
    }
    return this;
  }

  /** Appends a number to the open string (digits never need escaping). */
  public JsonWriter appendNumber(long v) {
    ensure(20);
    position += AsciiLongs.put(out, position, v);
    return this;
  }

  public JsonWriter endString() {
    put('"');
    return this;
  }

  public JsonWriter number(long v) {
    value();
    ensure(20);
    position += AsciiLongs.put(out, position, v);
    return this;
  }

  /** A number already in decimal text form (a FIX Price, say); written without quotes. */
  public JsonWriter rawNumber(Bytes src, int offset, int length) {
    value();
    ensure(length);
    out.putBytes(position, src, offset, length);
    position += length;
    return this;
  }

  public JsonWriter bool(boolean v) {
    value();
    if (v) {
      ascii("true");
    } else {
      ascii("false");
    }
    return this;
  }

  public JsonWriter nullValue() {
    value();
    ascii("null");
    return this;
  }

  /** ISO-8601 in UTC with nanoseconds, as ECS {@code @timestamp} wants: 2026-12-01T10:00:00.123456789Z. */
  public JsonWriter timestamp(long epochNanos) {
    value();
    // reuse the FIX formatter (it caches the date part): 20261201-10:00:00.123456789
    int n = timestamps.format(scratch, 0, epochNanos, TimestampPrecision.NANOS);
    ensure(n + 5);
    put('"');
    copy(0, 4);
    put('-');
    copy(4, 2);
    put('-');
    copy(6, 2);
    put('T');
    copy(9, n - 9);
    put('Z');
    put('"');
    return this;
  }

  /** Ends the document line (NDJSON). */
  public JsonWriter newline() {
    put('\n');
    return this;
  }

  private void copy(int from, int len) {
    out.putBytes(position, scratch, from, len);
    position += len;
  }

  private void value() {
    if (afterName) {
      afterName = false;
      return;
    }
    if (needsComma[depth]) {
      put(',');
    }
    needsComma[depth] = true;
  }

  private void push() {
    if (++depth >= MAX_DEPTH) {
      throw new IllegalStateException("JSON nested too deep");
    }
    needsComma[depth] = false;
  }

  private void pop() {
    if (depth == 0) {
      throw new IllegalStateException("unbalanced end");
    }
    depth--;
  }

  private void escape(CharSequence s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < 0x80) {
        escapeByte(c);
      } else if (c < 0x800) {
        ensure(2);
        out.putByte(position++, (byte) (0xC0 | (c >> 6)));
        out.putByte(position++, (byte) (0x80 | (c & 0x3F)));
      } else {
        ensure(3);
        out.putByte(position++, (byte) (0xE0 | (c >> 12)));
        out.putByte(position++, (byte) (0x80 | ((c >> 6) & 0x3F)));
        out.putByte(position++, (byte) (0x80 | (c & 0x3F)));
      }
    }
  }

  private void escapeByte(int b) {
    switch (b) {
      case '"' -> ascii("\\\"");
      case '\\' -> ascii("\\\\");
      case '\n' -> ascii("\\n");
      case '\r' -> ascii("\\r");
      case '\t' -> ascii("\\t");
      default -> {
        if (b >= 0x80) {
          // ISO-8859-1 to UTF-8
          ensure(2);
          out.putByte(position++, (byte) (0xC0 | (b >> 6)));
          out.putByte(position++, (byte) (0x80 | (b & 0x3F)));
        } else if (b == 0x7F) {
          unicodeEscape(b);
        } else {
          put((char) b);
        }
      }
    }
  }

  private void unicodeEscape(int b) {
    ensure(6);
    ascii("\\u00");
    out.putByte(position++, HEX[b >> 4]);
    out.putByte(position++, HEX[b & 0xF]);
  }

  private void ascii(String s) {
    ensure(s.length());
    for (int i = 0; i < s.length(); i++) {
      out.putByte(position++, (byte) s.charAt(i));
    }
  }

  private void put(char c) {
    ensure(1);
    out.putByte(position++, (byte) c);
  }

  private void ensure(int n) {
    if (position + n > out.capacity()) {
      throw new IndexOutOfBoundsException("JSON document larger than " + out.capacity() + " bytes");
    }
  }
}
