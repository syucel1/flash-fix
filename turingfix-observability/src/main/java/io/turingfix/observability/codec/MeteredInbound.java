package io.turingfix.observability.codec;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.NanoClock;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.dictionary.runtime.Validator;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.Framer;
import io.turingfix.tagvalue.Tokenizer;

/**
 * The receive path with metrics: frame, tokenize, validate, hand over - for every complete
 * message in a buffer - and count and time each step in {@link CodecMetrics}. One instance per
 * connection, used from its I/O thread only.
 *
 * <pre>{@code
 * int consumed = inbound.process(readBuffer, 0, bytesRead, listener);
 * // compact: keep readBuffer[consumed, bytesRead) for the next read
 * }</pre>
 */
@HotPath
public final class MeteredInbound {

  private final Framer framer;
  private final Tokenizer tokenizer;
  private final Validator validator;
  private final CodecMetrics metrics;
  private final NanoClock clock;
  private final FieldIndex fields;
  private final MessageStructure structure;
  private final ValidationResult result = new ValidationResult();

  public MeteredInbound(
      Framer framer, Tokenizer tokenizer, Validator validator, CodecMetrics metrics, NanoClock clock, int maxFields, int maxTag) {
    this.framer = framer;
    this.tokenizer = tokenizer;
    this.validator = validator;
    this.metrics = metrics;
    this.clock = clock;
    this.fields = new FieldIndex(maxFields);
    this.structure = new MessageStructure(maxFields, maxTag);
  }

  /**
   * Handles every complete message in {@code [offset, offset + length)}. Returns the number of
   * bytes consumed; the rest is an incomplete message to keep for the next read.
   */
  public int process(Bytes buf, int offset, int length, InboundListener listener) {
    int pos = offset;
    int end = offset + length;
    while (pos < end) {
      int framed = framer.frame(buf, pos, end - pos);
      if (framed == 0) {
        break; // need more bytes
      }
      if (framed < 0) {
        int skip = framer.skipLength();
        metrics.onFramingError(framed, skip);
        listener.onDropped(buf, pos, skip, framed);
        pos += skip;
        continue;
      }
      metrics.onReceived(framed);
      long start = clock.nanoTime();
      int n = tokenizer.tokenize(buf, pos, framed, fields);
      if (n < 0) {
        metrics.onTokenizeError();
        listener.onDropped(buf, pos, framed, n);
        pos += framed;
        continue;
      }
      boolean valid = validator.validate(buf, fields, structure, result);
      long took = clock.nanoTime() - start;
      int msgType = msgTypeField();
      if (msgType >= 0) {
        metrics.onDecoded(buf, fields.valueOffset(msgType), fields.valueLength(msgType), took);
      } else {
        metrics.onDecoded(buf, pos, 0, took);
      }
      if (valid) {
        listener.onMessage(buf, pos, framed, fields, structure);
      } else {
        metrics.onReject(result.reason());
        listener.onInvalid(buf, pos, framed, fields, structure, result);
      }
      pos += framed;
    }
    return pos - offset;
  }

  // MsgType is the third field in any well-formed message; fall back to a scan
  private int msgTypeField() {
    if (fields.count() > 2 && fields.tag(2) == 35) {
      return 2;
    }
    return fields.indexOf(35);
  }

  public CodecMetrics metrics() {
    return metrics;
  }
}
