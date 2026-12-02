package io.turingfix.dictionary.codec;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.text.AsciiView;
import io.turingfix.core.time.UtcTimestamps;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.tagvalue.FieldIndex;

/**
 * Typed reads of a field by its index in a {@link FieldIndex}; shared by generated message and
 * group decoders. A negative index means "not there" and gives the type's absent value.
 */
@HotPath
public final class FieldReader {

  Bytes buffer;
  FieldIndex fields;
  MessageStructure structure;
  private final AsciiView text = new AsciiView();

  void wrap(Bytes buffer, FieldIndex fields, MessageStructure structure) {
    this.buffer = buffer;
    this.fields = fields;
    this.structure = structure;
  }

  public Bytes buffer() {
    return buffer;
  }

  public FieldIndex fields() {
    return fields;
  }

  public MessageStructure structure() {
    return structure;
  }

  /** Shared view, valid until the next text read on this decoder; null if absent. */
  CharSequence text(int i) {
    return i < 0 ? null : text.wrap(buffer, fields.valueOffset(i), fields.valueLength(i));
  }

  long integer(int i) {
    return i < 0 ? AsciiLongs.INVALID : AsciiLongs.parse(buffer, fields.valueOffset(i), fields.valueLength(i));
  }

  byte character(int i) {
    return i < 0 || fields.valueLength(i) != 1 ? 0 : buffer.getByte(fields.valueOffset(i));
  }

  boolean bool(int i) {
    return i >= 0 && fields.valueLength(i) == 1 && buffer.getByte(fields.valueOffset(i)) == 'Y';
  }

  boolean decimal(int i, Decimal out) {
    return i >= 0 && out.parse(buffer, fields.valueOffset(i), fields.valueLength(i)) == Status.OK;
  }

  long timestamp(int i) {
    return i < 0 ? UtcTimestamps.INVALID : UtcTimestamps.parse(buffer, fields.valueOffset(i), fields.valueLength(i));
  }
}
