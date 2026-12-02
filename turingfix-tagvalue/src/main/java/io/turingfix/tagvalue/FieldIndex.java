package io.turingfix.tagvalue;

import io.turingfix.core.HotPath;

/**
 * Where each field of a message sits: tag, value offset (absolute, in the message's buffer) and
 * value length. Plain arrays, filled by a tokenizer, reused for every message on a connection.
 */
@HotPath
public final class FieldIndex {

  final int[] tags;
  final int[] offsets;
  final int[] lengths;
  int count;

  int errorOffset;
  int errorTag;

  public FieldIndex(int maxFields) {
    tags = new int[maxFields];
    offsets = new int[maxFields];
    lengths = new int[maxFields];
  }

  public int count() {
    return count;
  }

  public int capacity() {
    return tags.length;
  }

  public int tag(int i) {
    return tags[i];
  }

  public int valueOffset(int i) {
    return offsets[i];
  }

  public int valueLength(int i) {
    return lengths[i];
  }

  /** Position of the first field with this tag, or -1. Linear; MessageView adds an index. */
  public int indexOf(int tag) {
    for (int i = 0; i < count; i++) {
      if (tags[i] == tag) {
        return i;
      }
    }
    return -1;
  }

  /** Where tokenizing failed (absolute offset), when the tokenizer returned an error. */
  public int errorOffset() {
    return errorOffset;
  }

  /** Tag being parsed when tokenizing failed, 0 if the tag itself was the problem. */
  public int errorTag() {
    return errorTag;
  }

  void reset() {
    count = 0;
    errorOffset = 0;
    errorTag = 0;
  }

  boolean add(int tag, int offset, int length) {
    if (count == tags.length) {
      return false;
    }
    tags[count] = tag;
    offsets[count] = offset;
    lengths[count] = length;
    count++;
    return true;
  }
}
