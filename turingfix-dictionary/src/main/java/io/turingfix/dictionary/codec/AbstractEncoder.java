package io.turingfix.dictionary.codec;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.tagvalue.MessageWriter;

/**
 * Base of generated message encoders: typed setters over a {@link MessageWriter}. Fields are
 * written in the order the setters are called; FIX only cares about order inside groups, and the
 * generated group encoders keep the delimiter first.
 *
 * @param <S> the concrete encoder, so chained calls keep their type
 */
public abstract class AbstractEncoder<S extends AbstractEncoder<S>> {

  protected final MessageWriter writer = new MessageWriter();
  protected TimestampPrecision precision = TimestampPrecision.MILLIS;

  protected AbstractEncoder() {}

  public abstract String msgType();

  protected abstract String beginString();

  @SuppressWarnings("unchecked")
  protected final S self() {
    return (S) this;
  }

  /** Starts a message at {@code offset}; header fields come next. */
  public final S begin(Bytes buffer, int offset) {
    writer.begin(buffer, offset, beginString(), msgType());
    return self();
  }

  /** Precision used by timestamp setters, millis by default. */
  public final S timestampPrecision(TimestampPrecision precision) {
    this.precision = precision;
    return self();
  }

  /** Writes BodyLength and CheckSum; returns the message length. */
  public final int finish() {
    return writer.finish();
  }

  /** Where the finished message starts (inside the header gap). */
  public final int messageOffset() {
    return writer.messageOffset();
  }

  /** The underlying writer, for fields the dictionary doesn't know. */
  public final MessageWriter writer() {
    return writer;
  }
}
