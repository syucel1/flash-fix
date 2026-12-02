package io.turingfix.dictionary.runtime;

import io.turingfix.core.HotPath;
import io.turingfix.tagvalue.FieldIndex;

/**
 * Where every field of a message belongs: header, body or trailer, and which repeating-group
 * entry, if any. Filled by {@link Structurer}; reused for every message on a connection.
 *
 * <p>Group <em>instances</em> are numbered in the order their count field appears. Each field has
 * an owner (-1 for the top level) and an entry number within its owner.
 */
@HotPath
public final class MessageStructure {

  public static final int TOP = -1;

  private final int maxFields;
  final int[] owner;
  final int[] ownerEntry;

  // group instances
  int groupCount;
  final int[] groupCountTag;
  final int[] groupCountField;
  final int[] groupParent;
  final int[] groupParentEntry;
  final int[] groupDeclared;
  final int[] groupEntries;
  final int[] groupFirstEntry; // offset into entryStarts
  final int[] groupEnd; // field index just past the group
  final Scope[] groupScope;
  final int[] entryStarts;
  int entryCount;

  int fieldCount;
  int headerEnd;
  int trailerStart;
  int msgTypeField;
  MessageLayout layout;

  // first problem found while structuring, -1 if none
  int errorReason;
  int errorTag;
  int errorField;

  // duplicate detection: tagStamp[tag] == stamp means "already seen in the current scope".
  // Every scope instance (header, body, each group entry) gets a fresh value from nextStamp.
  final int[] tagStamp;
  int stamp;
  int nextStamp;

  public MessageStructure(int maxFields, int maxTag) {
    this.maxFields = maxFields;
    owner = new int[maxFields];
    ownerEntry = new int[maxFields];
    groupCountTag = new int[maxFields];
    groupCountField = new int[maxFields];
    groupParent = new int[maxFields];
    groupParentEntry = new int[maxFields];
    groupDeclared = new int[maxFields];
    groupEntries = new int[maxFields];
    groupFirstEntry = new int[maxFields];
    groupEnd = new int[maxFields];
    groupScope = new Scope[maxFields];
    entryStarts = new int[maxFields];
    tagStamp = new int[maxTag + 1];
  }

  void reset(FieldIndex fields) {
    if (fields.count() > maxFields) {
      throw new IllegalArgumentException("message has " + fields.count() + " fields, structure holds " + maxFields);
    }
    fieldCount = fields.count();
    groupCount = 0;
    entryCount = 0;
    headerEnd = 0;
    trailerStart = fieldCount;
    msgTypeField = -1;
    layout = null;
    errorReason = -1;
    errorTag = 0;
    errorField = -1;
    if (nextStamp > Integer.MAX_VALUE - 2 * maxFields) {
      java.util.Arrays.fill(tagStamp, 0);
      nextStamp = 0;
    }
  }

  /** Starts a new duplicate-detection scope. */
  void newScope() {
    stamp = ++nextStamp;
  }

  void fail(int reason, int tag, int field) {
    if (errorReason < 0) {
      errorReason = reason;
      errorTag = tag;
      errorField = field;
    }
  }

  /** The message's layout, or null if its MsgType isn't in the dictionary. */
  public MessageLayout layout() {
    return layout;
  }

  public int fieldCount() {
    return fieldCount;
  }

  /** First body field. */
  public int headerEnd() {
    return headerEnd;
  }

  /** First trailer field (fieldCount if there is no trailer). */
  public int trailerStart() {
    return trailerStart;
  }

  public boolean isHeader(int field) {
    return field < headerEnd && owner[field] == TOP;
  }

  public boolean isTrailer(int field) {
    return field >= trailerStart;
  }

  /** Group instance a field belongs to, or {@link #TOP}. */
  public int ownerOf(int field) {
    return owner[field];
  }

  public int entryOf(int field) {
    return ownerEntry[field];
  }

  /** SessionRejectReason of the first structural problem, or -1. */
  public int errorReason() {
    return errorReason;
  }

  public int errorTag() {
    return errorTag;
  }

  public int errorField() {
    return errorField;
  }

  // --- groups ---------------------------------------------------------------------------

  public int groupCount() {
    return groupCount;
  }

  public int groupCountTag(int group) {
    return groupCountTag[group];
  }

  /** NumInGroup value as sent. */
  public int declaredEntries(int group) {
    return groupDeclared[group];
  }

  /** Entries actually found. */
  public int entries(int group) {
    return groupEntries[group];
  }

  public int parentOf(int group) {
    return groupParent[group];
  }

  public int parentEntryOf(int group) {
    return groupParentEntry[group];
  }

  public Scope scopeOf(int group) {
    return groupScope[group];
  }

  /** Field index of the delimiter that starts {@code entry}. */
  public int entryStart(int group, int entry) {
    return entryStarts[groupFirstEntry[group] + entry];
  }

  /** Field index just past {@code entry}. */
  public int entryEnd(int group, int entry) {
    return entry + 1 < groupEntries[group] ? entryStart(group, entry + 1) : groupEnd[group];
  }

  /**
   * The group instance introduced by {@code countTag} inside {@code parent}/{@code parentEntry}
   * (use {@link #TOP} and 0 for the message body), or -1 if the message doesn't have it.
   */
  public int findGroup(int parent, int parentEntry, int countTag) {
    for (int g = 0; g < groupCount; g++) {
      if (groupCountTag[g] == countTag && groupParent[g] == parent && (parent == TOP || groupParentEntry[g] == parentEntry)) {
        return g;
      }
    }
    return -1;
  }

  /** Field index of {@code tag} directly in an entry (not in nested groups), or -1. */
  public int indexInEntry(FieldIndex fields, int group, int entry, int tag) {
    int end = entryEnd(group, entry);
    for (int i = entryStart(group, entry); i < end; i++) {
      if (fields.tag(i) == tag && owner[i] == group && ownerEntry[i] == entry) {
        return i;
      }
    }
    return -1;
  }

  /** Field index of {@code tag} at the top level (header, body or trailer), or -1. */
  public int indexAtTop(FieldIndex fields, int tag) {
    for (int i = 0; i < fieldCount; i++) {
      if (fields.tag(i) == tag && owner[i] == TOP) {
        return i;
      }
    }
    return -1;
  }
}
