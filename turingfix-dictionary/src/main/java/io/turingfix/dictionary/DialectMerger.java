package io.turingfix.dictionary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies a venue or firm dialect on top of a base dictionary. The overlay is an ordinary
 * (partial) dictionary file - usually QuickFIX XML with only the changes in it:
 *
 * <ul>
 *   <li><b>fields</b>: new tags are added; an existing tag takes the overlay's name and type, and
 *       its enum values are merged (new values appended, existing ones get the overlay's
 *       description);
 *   <li><b>messages, components, header, trailer</b>: members the base doesn't have are appended at
 *       the end; members it already has take the overlay's {@code required} flag (that's how a venue
 *       makes an optional field mandatory); new messages and components are added whole;
 *   <li>groups are matched by their NumInGroup field and merged the same way, recursively.
 * </ul>
 *
 * Nothing is ever removed; venues that forbid fields do it with validation settings, not by
 * deleting them from the dictionary.
 */
public final class DialectMerger {

  private DialectMerger() {}

  public static DataDictionary merge(DataDictionary base, DataDictionary overlay) {
    DataDictionary.Builder b = base.toBuilder();

    for (FieldDef f : overlay.fields()) {
      FieldDef existing = b.field(f.tag());
      b.field(existing == null ? f : mergeField(existing, f));
    }
    if (!overlay.header().isEmpty()) {
      b.header(mergeMembers(b.header(), overlay.header()));
    }
    if (!overlay.trailer().isEmpty()) {
      b.trailer(mergeMembers(b.trailer(), overlay.trailer()));
    }
    for (ComponentDef c : overlay.components()) {
      ComponentDef existing = b.component(c.name());
      b.component(existing == null ? c : new ComponentDef(c.name(), mergeMembers(existing.members(), c.members())));
    }
    for (MessageDef m : overlay.messages()) {
      MessageDef existing = b.message(m.msgType());
      b.message(
          existing == null
              ? m
              : new MessageDef(existing.name(), existing.msgType(), existing.category(), mergeMembers(existing.members(), m.members())));
    }
    return b.build();
  }

  /** Base plus overlay, then checked; throws if the result has errors. */
  public static DataDictionary mergeAndCheck(DataDictionary base, DataDictionary overlay) {
    DataDictionary merged = merge(base, overlay);
    DictionaryCheck.requireValid(merged);
    return merged;
  }

  private static FieldDef mergeField(FieldDef base, FieldDef overlay) {
    Map<String, EnumValue> values = new LinkedHashMap<>();
    for (EnumValue v : base.values()) {
      values.put(v.value(), v);
    }
    for (EnumValue v : overlay.values()) {
      values.put(v.value(), v);
    }
    return new FieldDef(base.tag(), overlay.name(), overlay.type(), new ArrayList<>(values.values()));
  }

  private static List<Member> mergeMembers(List<Member> base, List<Member> overlay) {
    List<Member> out = new ArrayList<>(base);
    for (Member o : overlay) {
      int i = indexOf(out, o);
      if (i < 0) {
        out.add(o);
        continue;
      }
      Member existing = out.get(i);
      out.set(
          i,
          switch (existing) {
            case Member.Group g when o instanceof Member.Group og ->
                new Member.Group(g.name(), og.required(), mergeMembers(g.members(), og.members()));
            case Member.Field f -> new Member.Field(f.name(), o.required());
            case Member.Component c -> new Member.Component(c.name(), o.required());
            default -> o;
          });
    }
    return out;
  }

  private static int indexOf(List<Member> members, Member m) {
    for (int i = 0; i < members.size(); i++) {
      Member x = members.get(i);
      if (x.name().equals(m.name()) && x.getClass() == m.getClass()) {
        return i;
      }
    }
    return -1;
  }
}
