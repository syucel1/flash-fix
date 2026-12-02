package io.turingfix.dictionary.runtime;

import io.turingfix.core.HotPath;

/**
 * The fields allowed at one level of a message - the header, a message body, the trailer, or one
 * repeating group's entries - in dictionary order, with a tag to position index.
 *
 * <p>Components are already inlined. A count field ({@code NoXXX}) has its group's scope attached
 * at the same position. For a group scope, position 0 is the delimiter.
 */
@HotPath
public final class Scope {

  private final int[] tags;
  private final boolean[] required;
  private final Scope[] groups;
  private final int requiredCount;

  // open addressing, tag -> position; keys are tags (never 0), 0 marks a free slot
  private final int[] slotTags;
  private final int[] slotPositions;
  private final int mask;

  Scope(int[] tags, boolean[] required, Scope[] groups) {
    this.tags = tags;
    this.required = required;
    this.groups = groups;
    int r = 0;
    for (boolean b : required) {
      if (b) {
        r++;
      }
    }
    this.requiredCount = r;
    int size = Integer.highestOneBit(Math.max(8, tags.length * 2) - 1) << 1;
    slotTags = new int[size];
    slotPositions = new int[size];
    mask = size - 1;
    for (int i = 0; i < tags.length; i++) {
      int slot = slot(tags[i]);
      while (slotTags[slot] != 0 && slotTags[slot] != tags[i]) {
        slot = (slot + 1) & mask;
      }
      if (slotTags[slot] == 0) { // first occurrence wins
        slotTags[slot] = tags[i];
        slotPositions[slot] = i;
      }
    }
  }

  private int slot(int tag) {
    return (tag * 0x9E37_79B9 >>> 16) & mask;
  }

  /** Position of {@code tag} in this scope, or -1. */
  public int positionOf(int tag) {
    int slot = slot(tag);
    int t;
    while ((t = slotTags[slot]) != 0) {
      if (t == tag) {
        return slotPositions[slot];
      }
      slot = (slot + 1) & mask;
    }
    return -1;
  }

  public boolean contains(int tag) {
    return positionOf(tag) >= 0;
  }

  public int size() {
    return tags.length;
  }

  public int tagAt(int position) {
    return tags[position];
  }

  public boolean isRequired(int position) {
    return required[position];
  }

  public int requiredCount() {
    return requiredCount;
  }

  /** The group a count field at {@code position} introduces, or null for a plain field. */
  public Scope groupAt(int position) {
    return groups[position];
  }

  /** The group introduced by count field {@code countTag}, or null. */
  public Scope group(int countTag) {
    int p = positionOf(countTag);
    return p < 0 ? null : groups[p];
  }

  /** First field of every entry; only meaningful for group scopes. */
  public int delimiter() {
    return tags.length == 0 ? 0 : tags[0];
  }
}
