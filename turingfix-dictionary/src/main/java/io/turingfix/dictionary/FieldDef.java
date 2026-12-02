package io.turingfix.dictionary;

import java.util.List;
import java.util.Objects;

/** A field in the dictionary's field list: tag, name, type and (optionally) allowed values. */
public record FieldDef(int tag, String name, FieldType type, List<EnumValue> values) {

  public FieldDef {
    if (tag <= 0) {
      throw new IllegalArgumentException("tag must be positive: " + tag);
    }
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(type, "type");
    values = List.copyOf(values);
  }

  public FieldDef(int tag, String name, FieldType type) {
    this(tag, name, type, List.of());
  }

  public boolean hasEnum() {
    return !values.isEmpty();
  }

  /** The enum entry with this wire value, or null. */
  public EnumValue value(String wire) {
    for (EnumValue v : values) {
      if (v.value().equals(wire)) {
        return v;
      }
    }
    return null;
  }

  /** User-defined range per the FIX spec: 5000-9999 and above 20000 (up to 39999 reserved). */
  public boolean isUserDefined() {
    return isUserDefinedTag(tag);
  }

  public static boolean isUserDefinedTag(int tag) {
    return (tag >= 5000 && tag <= 9999) || tag >= 20_000;
  }
}
