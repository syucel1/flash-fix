package io.turingfix.observability.codec;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.tagvalue.FieldIndex;

/** What {@link MeteredInbound} found in the stream. Everything passed in is only valid during the call. */
public interface InboundListener {

  /** A well-formed message that passed validation. */
  void onMessage(Bytes buffer, int offset, int length, FieldIndex fields, MessageStructure structure);

  /** Framed and tokenized, but invalid: the session answers with a Reject(3). */
  default void onInvalid(Bytes buffer, int offset, int length, FieldIndex fields, MessageStructure structure, ValidationResult result) {}

  /** Bytes dropped by the framer (garbled or oversized), or a message that didn't tokenize. */
  default void onDropped(Bytes buffer, int offset, int length, int status) {}
}
