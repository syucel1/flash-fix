package io.turingfix.tagvalue;

import io.turingfix.core.buffer.Bytes;

/**
 * Splits one framed message into fields.
 *
 * <p>Returns the number of fields, or a negative {@link io.turingfix.core.Status}: {@code
 * INVALID_TAG} (non-digit, leading zero, empty or zero tag), {@code MALFORMED_FIELD} (missing '='
 * or SOH), {@code INVALID_DATA_LENGTH} (bad Length value before a data field), {@code
 * TOO_MANY_FIELDS}. Details are in {@link FieldIndex#errorOffset()} / {@link
 * FieldIndex#errorTag()}.
 *
 * <p>Two implementations exist and must agree byte for byte; each connection uses one, so the
 * call site stays monomorphic.
 */
public interface Tokenizer {

  int tokenize(Bytes buffer, int offset, int length, FieldIndex out);
}
