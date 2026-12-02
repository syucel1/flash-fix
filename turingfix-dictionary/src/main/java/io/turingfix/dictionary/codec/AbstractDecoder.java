package io.turingfix.dictionary.codec;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.Decimal;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.tagvalue.FieldIndex;

/**
 * Base of generated message decoders: a flyweight over a tokenized and structured message. Body
 * and header fields are found at the top level of the {@link MessageStructure}, so a tag that
 * only occurs inside a group reads as absent here.
 *
 * <p>Absent values: text {@code null}, integers {@code AsciiLongs.INVALID}, chars {@code 0},
 * booleans {@code false}, timestamps {@code UtcTimestamps.INVALID}; decimals return false.
 */
public abstract class AbstractDecoder {

  protected final FieldReader reader = new FieldReader();

  protected AbstractDecoder() {}

  /** Re-points the decoder at a message. The structure must already be filled in. */
  public final void wrap(Bytes buffer, FieldIndex fields, MessageStructure structure) {
    reader.wrap(buffer, fields, structure);
    onWrap();
  }

  /** Hook for generated code to re-bind group decoders. */
  protected void onWrap() {}

  public abstract String msgType();

  public final Bytes buffer() {
    return reader.buffer;
  }

  public final FieldIndex fields() {
    return reader.fields;
  }

  public final MessageStructure structure() {
    return reader.structure;
  }

  protected final int find(int tag) {
    return reader.structure.indexAtTop(reader.fields, tag);
  }

  protected final CharSequence text(int tag) {
    return reader.text(find(tag));
  }

  protected final long integer(int tag) {
    return reader.integer(find(tag));
  }

  protected final byte character(int tag) {
    return reader.character(find(tag));
  }

  protected final boolean bool(int tag) {
    return reader.bool(find(tag));
  }

  protected final boolean decimal(int tag, Decimal out) {
    return reader.decimal(find(tag), out);
  }

  protected final long timestamp(int tag) {
    return reader.timestamp(find(tag));
  }
}
