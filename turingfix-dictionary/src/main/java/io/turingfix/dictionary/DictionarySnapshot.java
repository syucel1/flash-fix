package io.turingfix.dictionary;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Renders a dictionary as stable, diff-friendly text: one line per field and per message, with
 * the message layout reduced to counts and a checksum of its expanded structure. Used for golden
 * files, so any change to a loader or to a bundled spec shows up as a readable diff.
 */
public final class DictionarySnapshot {

  private DictionarySnapshot() {}

  public static String render(DataDictionary d) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ")
        .append(d.version())
        .append(' ')
        .append(d.version().beginString())
        .append(": ")
        .append(d.fields().size())
        .append(" fields, ")
        .append(d.components().size())
        .append(" components, ")
        .append(d.messages().size())
        .append(" messages\n");
    sb.append("header ").append(layout(d, d.header())).append('\n');
    sb.append("trailer ").append(layout(d, d.trailer())).append('\n');
    for (FieldDef f : d.fields()) {
      sb.append("field ").append(f.tag()).append(' ').append(f.name()).append(' ').append(f.type());
      if (f.hasEnum()) {
        List<String> values = new ArrayList<>();
        for (EnumValue v : f.values()) {
          values.add(v.value());
        }
        String joined = String.join(",", values);
        sb.append(" enum[").append(values.size()).append("] ");
        sb.append(joined.length() <= 60 ? joined : crc(joined));
      }
      sb.append('\n');
    }
    for (MessageDef m : d.messages()) {
      sb.append("message ")
          .append(m.msgType())
          .append(' ')
          .append(m.name())
          .append(' ')
          .append(m.category().name().toLowerCase(java.util.Locale.ROOT))
          .append(' ')
          .append(layout(d, m.members()))
          .append('\n');
    }
    return sb.toString();
  }

  // "fields=12 required=5 groups=2 depth=2 crc=1a2b3c4d"
  private static String layout(DataDictionary d, List<Member> members) {
    List<Member> expanded = d.expand(members);
    int[] counts = new int[4]; // fields, required, groups, max depth
    StringBuilder shape = new StringBuilder();
    walk(expanded, 1, counts, shape);
    return "fields="
        + counts[0]
        + " required="
        + counts[1]
        + " groups="
        + counts[2]
        + " depth="
        + counts[3]
        + " crc="
        + crc(shape.toString());
  }

  private static void walk(List<Member> members, int depth, int[] counts, StringBuilder shape) {
    counts[3] = Math.max(counts[3], members.isEmpty() ? 0 : depth);
    for (Member m : members) {
      counts[0]++;
      if (m.required()) {
        counts[1]++;
        shape.append('!');
      }
      shape.append(m.name());
      if (m instanceof Member.Group g) {
        counts[2]++;
        shape.append('[');
        walk(g.members(), depth + 1, counts, shape);
        shape.append(']');
      }
      shape.append(' ');
    }
  }

  private static String crc(String s) {
    CRC32 crc = new CRC32();
    crc.update(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    return HexFormat.of().toHexDigits((int) crc.getValue());
  }
}
