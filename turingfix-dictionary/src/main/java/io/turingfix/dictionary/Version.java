package io.turingfix.dictionary;

import java.util.Objects;

/**
 * Which FIX version a dictionary describes. FIX 5.x application dictionaries run over FIXT 1.1,
 * so their BeginString is "FIXT.1.1" and the version travels in ApplVerID(1128) instead.
 *
 * @param type "FIX" or "FIXT"
 */
public record Version(String type, int major, int minor, int servicePack) {

  public static final Version FIX40 = new Version("FIX", 4, 0, 0);
  public static final Version FIX41 = new Version("FIX", 4, 1, 0);
  public static final Version FIX42 = new Version("FIX", 4, 2, 0);
  public static final Version FIX43 = new Version("FIX", 4, 3, 0);
  public static final Version FIX44 = new Version("FIX", 4, 4, 0);
  public static final Version FIX50 = new Version("FIX", 5, 0, 0);
  public static final Version FIX50SP1 = new Version("FIX", 5, 0, 1);
  public static final Version FIX50SP2 = new Version("FIX", 5, 0, 2);
  public static final Version FIXT11 = new Version("FIXT", 1, 1, 0);

  public Version {
    Objects.requireNonNull(type, "type");
    if (!type.equals("FIX") && !type.equals("FIXT")) {
      throw new IllegalArgumentException("type must be FIX or FIXT: " + type);
    }
  }

  public boolean isTransport() {
    return type.equals("FIXT");
  }

  /** True for application versions that need a FIXT transport (FIX 5.0 and later). */
  public boolean usesFixt() {
    return !isTransport() && major >= 5;
  }

  /** BeginString(8) on the wire. */
  public String beginString() {
    if (usesFixt()) {
      return "FIXT.1.1";
    }
    return type + "." + major + "." + minor;
  }

  /** ApplVerID(1128) value, or null for versions that predate it. */
  public String applVerId() {
    if (isTransport()) {
      return null;
    }
    return switch (major * 100 + minor * 10 + servicePack) {
      case 400 -> "2";
      case 410 -> "3";
      case 420 -> "4";
      case 430 -> "5";
      case 440 -> "6";
      case 500 -> "7";
      case 501 -> "8";
      case 502 -> "9";
      default -> null;
    };
  }

  /**
   * Parses a version string as found in Orchestra files and configs: "FIX.4.4", "FIXT.1.1",
   * "FIX.5.0SP2", "FIX44", "FIX50SP1". "FIX.Latest" maps to FIX 5.0 SP2, which is what it extends.
   */
  public static Version parse(String text) {
    String s = text.trim().toUpperCase(java.util.Locale.ROOT).replace(".", "");
    if (s.equals("FIXLATEST")) {
      return FIX50SP2;
    }
    String type = s.startsWith("FIXT") ? "FIXT" : "FIX";
    String rest = s.substring(type.length());
    int sp = 0;
    int spAt = rest.indexOf("SP");
    if (spAt >= 0) {
      sp = Integer.parseInt(rest.substring(spAt + 2));
      rest = rest.substring(0, spAt);
    }
    if (rest.length() != 2 || !Character.isDigit(rest.charAt(0)) || !Character.isDigit(rest.charAt(1))) {
      throw new IllegalArgumentException("not a FIX version: " + text);
    }
    return new Version(type, rest.charAt(0) - '0', rest.charAt(1) - '0', sp);
  }

  /** Short name as used for files and packages: FIX44, FIX50SP2, FIXT11. */
  public String id() {
    return type + major + minor + (servicePack > 0 ? "SP" + servicePack : "");
  }

  @Override
  public String toString() {
    return id();
  }
}
