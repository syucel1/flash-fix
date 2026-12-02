package io.turingfix.dictionary.codec;

import io.turingfix.core.number.Decimal;
import io.turingfix.dictionary.runtime.MessageStructure;

/**
 * Base of generated repeating-group decoders. Bound to one group instance by its parent; moves
 * between entries with {@link #next()} or {@link #entry(int)}.
 *
 * <pre>{@code
 * NoPartyIDsDecoder parties = order.noPartyIDs();
 * while (parties.next()) {
 *   CharSequence id = parties.partyID();
 * }
 * }</pre>
 */
public abstract class AbstractGroupDecoder {

  private FieldReader reader;
  private int group = -1;
  private int entry = -1;

  protected AbstractGroupDecoder() {}

  /** NumInGroup tag of this group. */
  protected abstract int countTag();

  /** Hook for generated code to re-bind nested group decoders to the current entry. */
  protected void onEntry() {}

  /** Binds to this group inside {@code parentGroup}/{@code parentEntry} of the parent's message. */
  protected final void bind(FieldReader reader, int parentGroup, int parentEntry) {
    this.reader = reader;
    this.group = reader.structure.findGroup(parentGroup, parentEntry, countTag());
    this.entry = -1;
  }

  /** For generated code: bind a nested decoder to this decoder's current entry. */
  protected final void bindNested(AbstractGroupDecoder nested) {
    nested.bind(reader, group, entry);
  }

  /** For generated code: bind a top-level group decoder from a message decoder. */
  protected static void bindTop(AbstractGroupDecoder decoder, FieldReader reader) {
    decoder.bind(reader, MessageStructure.TOP, 0);
  }

  /** Entries present in the message (0 if the group is absent). */
  public final int count() {
    return group < 0 ? 0 : reader.structure.entries(group);
  }

  public final boolean isPresent() {
    return group >= 0;
  }

  /** Advances to the next entry; false when there are no more. */
  public final boolean next() {
    if (entry + 1 >= count()) {
      return false;
    }
    entry++;
    onEntry();
    return true;
  }

  /** Moves to entry {@code i} (0-based). */
  public final AbstractGroupDecoder entry(int i) {
    if (i < 0 || i >= count()) {
      throw new IndexOutOfBoundsException("entry " + i + " of " + count());
    }
    entry = i;
    onEntry();
    return this;
  }

  /** Back to before the first entry, so {@link #next()} starts over. */
  public final void rewind() {
    entry = -1;
  }

  protected final int find(int tag) {
    return entry < 0 ? -1 : reader.structure.indexInEntry(reader.fields, group, entry, tag);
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
