package io.turingfix.dictionary;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Human-readable differences between two dictionaries. Used to cross-check one source of truth
 * against another (QuickFIX XML vs Orchestra, a dialect vs its base) and in tests, where "no
 * differences" reads better than a failed equals on two 900-field objects.
 *
 * <p>Messages are compared on their expanded layout, so moving fields into a component isn't a
 * difference unless it changes what goes on the wire.
 */
public final class DictionaryDiff {

  private DictionaryDiff() {}

  public static List<String> compare(DataDictionary a, DataDictionary b) {
    List<String> out = new ArrayList<>();
    if (!a.version().equals(b.version())) {
      out.add("version " + a.version() + " != " + b.version());
    }
    compareFields(a, b, out);
    compareLayout("header", a.expand(a.header()), b.expand(b.header()), out);
    compareLayout("trailer", a.expand(a.trailer()), b.expand(b.trailer()), out);

    Set<String> types = new LinkedHashSet<>();
    a.messages().forEach(m -> types.add(m.msgType()));
    b.messages().forEach(m -> types.add(m.msgType()));
    for (String type : types) {
      MessageDef ma = a.message(type);
      MessageDef mb = b.message(type);
      if (ma == null) {
        out.add("message " + type + " (" + mb.name() + ") only on the right");
      } else if (mb == null) {
        out.add("message " + type + " (" + ma.name() + ") only on the left");
      } else {
        String where = "message " + type;
        if (!ma.name().equals(mb.name())) {
          out.add(where + " name " + ma.name() + " != " + mb.name());
        }
        if (ma.category() != mb.category()) {
          out.add(where + " category " + ma.category() + " != " + mb.category());
        }
        compareLayout(where, a.expand(ma.members()), b.expand(mb.members()), out);
      }
    }
    return out;
  }

  private static void compareFields(DataDictionary a, DataDictionary b, List<String> out) {
    Set<Integer> tags = new LinkedHashSet<>();
    a.fields().forEach(f -> tags.add(f.tag()));
    b.fields().forEach(f -> tags.add(f.tag()));
    for (int tag : tags) {
      FieldDef fa = a.field(tag);
      FieldDef fb = b.field(tag);
      if (fa == null) {
        out.add("field " + tag + " (" + fb.name() + ") only on the right");
      } else if (fb == null) {
        out.add("field " + tag + " (" + fa.name() + ") only on the left");
      } else {
        String where = "field " + tag;
        if (!fa.name().equals(fb.name())) {
          out.add(where + " name " + fa.name() + " != " + fb.name());
        }
        if (fa.type() != fb.type()) {
          out.add(where + " type " + fa.type() + " != " + fb.type());
        }
        if (!fa.values().equals(fb.values())) {
          out.add(where + " enum values differ (" + fa.values().size() + " vs " + fb.values().size() + ")");
        }
      }
    }
  }

  private static void compareLayout(String where, List<Member> a, List<Member> b, List<String> out) {
    int n = Math.max(a.size(), b.size());
    for (int i = 0; i < n; i++) {
      Member ma = i < a.size() ? a.get(i) : null;
      Member mb = i < b.size() ? b.get(i) : null;
      if (ma == null || mb == null) {
        out.add(where + " member " + i + ": " + describe(ma) + " != " + describe(mb));
        return; // the rest would just be noise
      }
      if (!ma.name().equals(mb.name()) || ma.getClass() != mb.getClass()) {
        out.add(where + " member " + i + ": " + describe(ma) + " != " + describe(mb));
        return;
      }
      if (ma.required() != mb.required()) {
        out.add(where + " " + ma.name() + " required " + ma.required() + " != " + mb.required());
      }
      if (ma instanceof Member.Group ga && mb instanceof Member.Group gb) {
        compareLayout(where + "/" + ga.name(), ga.members(), gb.members(), out);
      }
    }
  }

  private static String describe(Member m) {
    if (m == null) {
      return "(nothing)";
    }
    return (m instanceof Member.Group ? "group " : "") + m.name() + (m.required() ? "!" : "");
  }

  /** Convenience for assertions: true when {@link #compare} finds nothing. */
  public static boolean same(DataDictionary a, DataDictionary b) {
    return compare(Objects.requireNonNull(a), Objects.requireNonNull(b)).isEmpty();
  }
}
