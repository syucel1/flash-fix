package io.turingfix.tagvalue;

import io.turingfix.core.HotPath;
import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.text.AsciiView;
import io.turingfix.core.time.UtcTimestamps;
import java.util.Arrays;

/**
 * Zero-copy view of one tokenized message. One instance per connection, re-pointed for every
 * message with {@link #wrap}; only valid until the next wrap (in practice: until the callback that
 * received it returns).
 *
 * <p>Without a dictionary there are no groups, so lookups return the <em>first</em> occurrence of
 * a tag - the same thing QuickFIX/J does when UseDataDictionary=N. That includes the header
 * fields: a repeated 34 or 43 is the session layer's problem (reject reason 13), not the view's.
 * Dictionary-aware structure comes in M3.
 *
 * <p>Getters that return text hand out a shared {@link AsciiView}; copy it if you need it after
 * the next call.
 */
@HotPath
public final class MessageView {

  private static final int LINEAR_SCAN_LIMIT = 12;

  private Bytes buffer;
  private int offset;
  private int length;
  private FieldIndex fields;

  // header values pulled out once per message
  private int msgTypeField = -1;
  private long seqNum;
  private boolean possDup;
  private boolean possResend;

  // first-occurrence hash index, built lazily for longer messages
  private final int[] hashTags;
  private final int[] hashFields;
  private final int[] hashStamps;
  private final int hashMask;
  private final int maxIndexedFields;
  private int generation;
  private boolean indexed;

  private final AsciiView text = new AsciiView();
  private final AsciiView msgTypeText = new AsciiView();

  /**
   * @param maxFields the most fields a message is expected to have, normally the capacity of the
   *     {@link FieldIndex} it is used with. Bigger messages still work, they just fall back to a
   *     linear search.
   */
  public MessageView(int maxFields) {
    int size = Integer.highestOneBit(Math.max(16, maxFields * 2) - 1) << 1;
    hashTags = new int[size];
    hashFields = new int[size];
    hashStamps = new int[size];
    hashMask = size - 1;
    // keep the table at most half full, so probe chains stay short and always hit an empty slot
    maxIndexedFields = size / 2;
  }

  /** Points the view at a message that {@code fields} was just filled from. */
  public MessageView wrap(Bytes buffer, int offset, int length, FieldIndex fields) {
    this.buffer = buffer;
    this.offset = offset;
    this.length = length;
    this.fields = fields;
    this.indexed = false;
    if (++generation == 0) {
      Arrays.fill(hashStamps, 0);
      generation = 1;
    }

    msgTypeField = -1;
    int seqNumField = -1;
    int possDupField = -1;
    int possResendField = -1;
    int n = fields.count;
    int[] tags = fields.tags;
    for (int i = n - 1; i >= 0; i--) { // backwards, so the first occurrence is the one that sticks
      switch (tags[i]) {
        case Tags.MSG_TYPE -> msgTypeField = i;
        case Tags.MSG_SEQ_NUM -> seqNumField = i;
        case Tags.POSS_DUP_FLAG -> possDupField = i;
        case Tags.POSS_RESEND -> possResendField = i;
        default -> {}
      }
    }
    seqNum =
        seqNumField < 0
            ? -1
            : AsciiLongs.parse(buffer, fields.offsets[seqNumField], fields.lengths[seqNumField]);
    possDup = possDupField >= 0 && isYes(possDupField);
    possResend = possResendField >= 0 && isYes(possResendField);
    if (msgTypeField >= 0) {
      msgTypeText.wrap(buffer, fields.offsets[msgTypeField], fields.lengths[msgTypeField]);
    } else {
      msgTypeText.wrap(buffer, offset, 0);
    }
    return this;
  }

  private boolean isYes(int field) {
    return fields.lengths[field] == 1 && buffer.getByte(fields.offsets[field]) == 'Y';
  }

  public Bytes buffer() {
    return buffer;
  }

  public int offset() {
    return offset;
  }

  public int length() {
    return length;
  }

  public FieldIndex fields() {
    return fields;
  }

  public int fieldCount() {
    return fields.count;
  }

  public int tagAt(int i) {
    return fields.tags[i];
  }

  public CharSequence valueAt(int i) {
    return text.wrap(buffer, fields.offsets[i], fields.lengths[i]);
  }

  /** MsgType(35) as a view; empty if missing. */
  public AsciiView msgType() {
    return msgTypeText;
  }

  public boolean isMsgType(CharSequence type) {
    return msgTypeText.contentEquals(type);
  }

  /** MsgSeqNum(34), or -1 if missing, or {@link AsciiLongs#INVALID} if not a number. */
  public long seqNum() {
    return seqNum;
  }

  public boolean possDup() {
    return possDup;
  }

  public boolean possResend() {
    return possResend;
  }

  public boolean has(int tag) {
    return indexOf(tag) >= 0;
  }

  /** Field position of the first occurrence of {@code tag}, or -1. */
  public int indexOf(int tag) {
    int n = fields.count;
    if (n <= LINEAR_SCAN_LIMIT || n > maxIndexedFields) {
      int[] tags = fields.tags;
      for (int i = 0; i < n; i++) {
        if (tags[i] == tag) {
          return i;
        }
      }
      return -1;
    }
    if (!indexed) {
      buildIndex();
    }
    int slot = hash(tag);
    while (hashStamps[slot] == generation) {
      if (hashTags[slot] == tag) {
        return hashFields[slot];
      }
      slot = (slot + 1) & hashMask;
    }
    return -1;
  }

  private void buildIndex() {
    int n = fields.count;
    int[] tags = fields.tags;
    for (int i = 0; i < n; i++) {
      int tag = tags[i];
      int slot = hash(tag);
      while (hashStamps[slot] == generation) {
        if (hashTags[slot] == tag) {
          break; // keep the first occurrence
        }
        slot = (slot + 1) & hashMask;
      }
      if (hashStamps[slot] != generation) {
        hashStamps[slot] = generation;
        hashTags[slot] = tag;
        hashFields[slot] = i;
      }
    }
    indexed = true;
  }

  private int hash(int tag) {
    return (tag * 0x9E37_79B9 >>> 16) & hashMask;
  }

  /** Text value of the first {@code tag}, or {@code null} if absent. Shared view - see class doc. */
  public CharSequence ascii(int tag) {
    int i = indexOf(tag);
    return i < 0 ? null : text.wrap(buffer, fields.offsets[i], fields.lengths[i]);
  }

  /** Integer value, or {@link AsciiLongs#INVALID} if absent or not a number. */
  public long longValue(int tag) {
    int i = indexOf(tag);
    return i < 0 ? AsciiLongs.INVALID : AsciiLongs.parse(buffer, fields.offsets[i], fields.lengths[i]);
  }

  /** Single-character value, or 0 if absent or longer than one byte. */
  public byte charValue(int tag) {
    int i = indexOf(tag);
    return i >= 0 && fields.lengths[i] == 1 ? buffer.getByte(fields.offsets[i]) : 0;
  }

  /** Y/N; anything else (including absent) is false. */
  public boolean booleanValue(int tag) {
    int i = indexOf(tag);
    return i >= 0 && isYes(i);
  }

  /** Writes into {@code out}; returns OK, FIELD_NOT_FOUND or INVALID_DECIMAL. */
  public int decimal(int tag, Decimal out) {
    int i = indexOf(tag);
    if (i < 0) {
      return Status.FIELD_NOT_FOUND;
    }
    return out.parse(buffer, fields.offsets[i], fields.lengths[i]);
  }

  /** UTCTimestamp as epoch nanos, or {@link UtcTimestamps#INVALID}. */
  public long utcTimestampNanos(int tag) {
    int i = indexOf(tag);
    return i < 0
        ? UtcTimestamps.INVALID
        : UtcTimestamps.parse(buffer, fields.offsets[i], fields.lengths[i]);
  }

  /** Absolute offset and length of a value, for callers that want the raw bytes. */
  public int valueOffset(int field) {
    return fields.offsets[field];
  }

  public int valueLength(int field) {
    return fields.lengths[field];
  }
}
