package io.turingfix.dictionary.runtime;

import static io.turingfix.dictionary.runtime.SessionRejectReason.INCORRECT_DATA_FORMAT_FOR_VALUE;
import static io.turingfix.dictionary.runtime.SessionRejectReason.INCORRECT_NUMINGROUP_COUNT_FOR_REPEATING_GROUP;
import static io.turingfix.dictionary.runtime.SessionRejectReason.INVALID_MSGTYPE;
import static io.turingfix.dictionary.runtime.SessionRejectReason.REPEATING_GROUP_FIELDS_OUT_OF_ORDER;
import static io.turingfix.dictionary.runtime.SessionRejectReason.REQUIRED_TAG_MISSING;
import static io.turingfix.dictionary.runtime.SessionRejectReason.TAG_APPEARS_MORE_THAN_ONCE;
import static io.turingfix.dictionary.runtime.SessionRejectReason.TAG_SPECIFIED_OUT_OF_REQUIRED_ORDER;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.Tags;

/**
 * Splits a tokenized message into header, body, trailer and repeating-group entries using a
 * {@link CompiledDictionary}. Single pass, recursive only as deep as the groups nest.
 *
 * <p>Rules, as in QuickFIX/J:
 *
 * <ul>
 *   <li>the header is the leading run of header tags; the trailer is the trailing run of trailer
 *       tags. A header or trailer tag anywhere else is out of order (14);
 *   <li>a group starts after its NumInGroup field; every entry starts with the delimiter (the
 *       group's first field), and the group ends at the first tag that isn't part of it;
 *   <li>inside an entry, fields must follow dictionary order (15) unless
 *       ValidateUnorderedGroupFields is off; the number of entries must match NumInGroup (16);
 *   <li>a tag repeated outside a group is 13.
 * </ul>
 *
 * Only the first problem is kept; the structure is still filled in as far as possible.
 */
@HotPath
public final class Structurer {

  private final CompiledDictionary dictionary;
  private final ValidationSettings settings;

  public Structurer(CompiledDictionary dictionary, ValidationSettings settings) {
    this.dictionary = dictionary;
    this.settings = settings;
  }

  /** Fills {@code out}; returns its {@link MessageStructure#errorReason()}. */
  public int structure(Bytes buf, FieldIndex fields, MessageStructure out) {
    out.reset(fields);
    int n = fields.count();
    Scope header = dictionary.header();
    Scope trailer = dictionary.trailer();

    // header: the leading run of header tags (header groups such as NoHops included)
    int i = 0;
    out.newScope();
    while (i < n && header.contains(fields.tag(i))) {
      int tag = fields.tag(i);
      if (tag == Tags.MSG_TYPE && out.msgTypeField < 0) {
        out.msgTypeField = i;
      }
      Scope group = header.group(tag);
      if (group != null) {
        i = parseGroup(buf, fields, out, group, i, n, MessageStructure.TOP, 0);
      } else {
        top(out, fields, i);
        i++;
      }
    }
    out.headerEnd = i;

    // trailer: the trailing run of trailer tags
    int t = n;
    while (t > i && trailer.contains(fields.tag(t - 1))) {
      t--;
    }
    out.trailerStart = t;
    for (int k = t; k < n; k++) {
      top(out, fields, k);
    }

    if (out.msgTypeField < 0) {
      out.fail(REQUIRED_TAG_MISSING, Tags.MSG_TYPE, -1);
      return out.errorReason;
    }
    MessageLayout layout =
        dictionary.message(buf, fields.valueOffset(out.msgTypeField), fields.valueLength(out.msgTypeField));
    out.layout = layout;
    if (layout == null) {
      out.fail(INVALID_MSGTYPE, Tags.MSG_TYPE, out.msgTypeField);
      return out.errorReason;
    }

    // body
    out.newScope();
    Scope body = layout.body();
    while (i < t) {
      int tag = fields.tag(i);
      int pos = body.positionOf(tag);
      Scope group = pos < 0 ? null : body.groupAt(pos);
      if (group != null) {
        i = parseGroup(buf, fields, out, group, i, t, MessageStructure.TOP, 0);
        continue;
      }
      if (pos < 0 && settings.validateFieldsOutOfOrder() && (header.contains(tag) || trailer.contains(tag))) {
        out.fail(TAG_SPECIFIED_OUT_OF_REQUIRED_ORDER, tag, i);
      }
      top(out, fields, i);
      i++;
    }
    return out.errorReason;
  }

  private void top(MessageStructure out, FieldIndex fields, int i) {
    out.owner[i] = MessageStructure.TOP;
    out.ownerEntry[i] = 0;
    checkDuplicate(out, fields.tag(i), i);
  }

  private void checkDuplicate(MessageStructure out, int tag, int i) {
    if (tag < out.tagStamp.length) {
      if (out.tagStamp[tag] == out.stamp) {
        out.fail(TAG_APPEARS_MORE_THAN_ONCE, tag, i);
      }
      out.tagStamp[tag] = out.stamp;
    }
  }

  /**
   * Parses the group whose count field is at {@code countField}. Returns the index of the first
   * field after the group.
   */
  private int parseGroup(
      Bytes buf, FieldIndex fields, MessageStructure out, Scope group, int countField, int end, int parent, int parentEntry) {
    int countTag = fields.tag(countField);
    out.owner[countField] = parent;
    out.ownerEntry[countField] = parentEntry;
    checkDuplicate(out, countTag, countField);
    int parentStamp = out.stamp;

    long declared = AsciiLongs.parse(buf, fields.valueOffset(countField), fields.valueLength(countField));
    if (declared < 0 || declared > Integer.MAX_VALUE) {
      out.fail(INCORRECT_DATA_FORMAT_FOR_VALUE, countTag, countField);
      declared = 0;
    }

    int g = out.groupCount++;
    out.groupCountTag[g] = countTag;
    out.groupCountField[g] = countField;
    out.groupParent[g] = parent;
    out.groupParentEntry[g] = parentEntry;
    out.groupDeclared[g] = (int) declared;
    out.groupEntries[g] = 0;
    out.groupFirstEntry[g] = out.entryCount;
    out.groupScope[g] = group;

    int delimiter = group.delimiter();
    int entries = 0;
    int lastPos = -1;
    int i = countField + 1;
    while (i < end) {
      int tag = fields.tag(i);
      int pos = group.positionOf(tag);
      if (pos < 0) {
        // first tag that isn't part of the group ends it
        if (entries != declared) {
          out.fail(INCORRECT_NUMINGROUP_COUNT_FOR_REPEATING_GROUP, countTag, countField);
        }
        break;
      }
      if (tag == delimiter) {
        out.entryStarts[out.entryCount++] = i;
        entries++;
        out.groupEntries[g] = entries;
        out.newScope(); // each entry is its own scope for duplicates
        lastPos = 0;
      } else if (entries == 0) {
        // group must start with the delimiter
        out.fail(REPEATING_GROUP_FIELDS_OUT_OF_ORDER, tag, i);
        break;
      } else if (pos < lastPos && settings.validateUnorderedGroupFields()) {
        out.fail(REPEATING_GROUP_FIELDS_OUT_OF_ORDER, tag, i);
      } else {
        lastPos = pos;
      }

      Scope nested = group.groupAt(pos);
      if (nested != null) {
        i = parseGroup(buf, fields, out, nested, i, end, g, entries - 1);
        continue;
      }
      out.owner[i] = g;
      out.ownerEntry[i] = entries - 1;
      if (tag != delimiter) {
        checkDuplicate(out, tag, i);
      } else if (tag < out.tagStamp.length) {
        out.tagStamp[tag] = out.stamp;
      }
      i++;
    }
    out.groupEnd[g] = i;
    out.stamp = parentStamp; // back in the parent's scope
    return i;
  }
}
