package io.turingfix.codegen;

import java.util.Locale;
import java.util.Set;

/** Turns FIX names into Java identifiers. */
final class Names {

  private static final Set<String> KEYWORDS =
      Set.of(
          "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
          "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally",
          "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface",
          "long", "native", "new", "package", "private", "protected", "public", "return", "short",
          "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
          "transient", "try", "void", "volatile", "while", "true", "false", "null", "var", "yield",
          "record", "sealed", "permits");

  /** Methods the generated classes (or their bases) already have. */
  private static final Set<String> RESERVED =
      Set.of(
          "count", "next", "entry", "rewind", "isPresent", "wrap", "msgType", "buffer", "fields",
          "structure", "begin", "finish", "messageOffset", "writer", "end", "timestampPrecision",
          "getClass", "hashCode", "equals", "toString", "notify", "wait");

  private Names() {}

  /** "ClOrdID" -> "clOrdID", "MDEntryPx" -> "mdEntryPx", "NoPartyIDs" -> "noPartyIDs". */
  static String method(String fixName) {
    String n = identifier(fixName);
    int upper = 0;
    while (upper < n.length() && Character.isUpperCase(n.charAt(upper))) {
      upper++;
    }
    String m;
    if (upper == 0) {
      m = n;
    } else if (upper == 1 || upper == n.length()) {
      m = n.substring(0, upper).toLowerCase(Locale.ROOT) + n.substring(upper);
    } else {
      // "MDEntryPx": keep the capital that starts the next word
      m = n.substring(0, upper - 1).toLowerCase(Locale.ROOT) + n.substring(upper - 1);
    }
    if (KEYWORDS.contains(m) || RESERVED.contains(m)) {
      return m + "Field";
    }
    return m;
  }

  /** "ClOrdID" -> "CL_ORD_ID", "NoPartyIDs" -> "NO_PARTY_IDS", "MDEntryPx" -> "MD_ENTRY_PX". */
  static String constant(String fixName) {
    // "IDs" is one word ("NoPartyIDs" -> NO_PARTY_IDS, not NO_PARTY_I_DS)
    String n = identifier(fixName).replaceAll("IDs(?=[A-Z0-9]|$)", "Ids");
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < n.length(); i++) {
      char c = n.charAt(i);
      if (i > 0 && Character.isUpperCase(c)) {
        char prev = n.charAt(i - 1);
        boolean nextLower = i + 1 < n.length() && Character.isLowerCase(n.charAt(i + 1));
        if (Character.isLowerCase(prev) || Character.isDigit(prev) || (Character.isUpperCase(prev) && nextLower)) {
          sb.append('_');
        }
      }
      sb.append(Character.toUpperCase(c));
    }
    return sb.toString();
  }

  /** Enum descriptions are usually already constants ("PARTIALLY_FILLED"), but not always. */
  static String enumConstant(String description, String value) {
    String d = description.isBlank() ? "VALUE_" + value : description;
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < d.length(); i++) {
      char c = d.charAt(i);
      sb.append(Character.isLetterOrDigit(c) && c < 128 ? Character.toUpperCase(c) : '_');
    }
    String s = sb.toString().replaceAll("_+", "_");
    if (s.startsWith("_") && s.length() > 1 && !Character.isDigit(s.charAt(1))) {
      s = s.substring(1);
    }
    if (s.isEmpty() || Character.isDigit(s.charAt(0)) || s.equals("_")) {
      s = "V_" + s;
    }
    return s;
  }

  /** A class name from a FIX name ("NewOrderSingle" stays as it is). */
  static String type(String fixName) {
    String n = identifier(fixName);
    return Character.toUpperCase(n.charAt(0)) + n.substring(1);
  }

  /** "FIX44" -> "Fix44", "FIX50SP2" -> "Fix50sp2". */
  static String prefix(String versionId) {
    return versionId.charAt(0) + versionId.substring(1).toLowerCase(Locale.ROOT);
  }

  static String javaString(String s) {
    StringBuilder sb = new StringBuilder("\"");
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        default -> {
          if (c < 0x20 || c > 0x7E) {
            sb.append(String.format("\\u%04x", (int) c));
          } else {
            sb.append(c);
          }
        }
      }
    }
    return sb.append('"').toString();
  }

  private static String identifier(String s) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isLetterOrDigit(c) && c < 128) {
        sb.append(c);
      }
    }
    if (sb.isEmpty()) {
      throw new IllegalArgumentException("no usable characters in name '" + s + "'");
    }
    if (Character.isDigit(sb.charAt(0))) {
      sb.insert(0, '_');
    }
    return sb.toString();
  }
}
