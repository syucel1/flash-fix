package io.turingfix.dictionary.codec;

import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.tagvalue.MessageWriter;

/**
 * Base of generated group encoders. Created by the parent encoder when the NumInGroup field is
 * written; the caller then writes each entry starting with the delimiter, and {@link #end()}
 * returns to the parent.
 *
 * @param <S> this encoder
 * @param <P> the parent encoder (message or enclosing group)
 */
public abstract class AbstractGroupEncoder<S extends AbstractGroupEncoder<S, P>, P> {

  protected MessageWriter writer;
  protected TimestampPrecision precision = TimestampPrecision.MILLIS;
  private P parent;

  protected AbstractGroupEncoder() {}

  protected final S start(MessageWriter writer, TimestampPrecision precision, P parent, int countTag, int count) {
    this.writer = writer;
    this.precision = precision;
    this.parent = parent;
    writer.putLong(countTag, count);
    return self();
  }

  @SuppressWarnings("unchecked")
  protected final S self() {
    return (S) this;
  }

  /** Back to the encoder that started this group. */
  public final P end() {
    return parent;
  }
}
