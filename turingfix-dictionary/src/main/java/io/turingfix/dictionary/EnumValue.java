package io.turingfix.dictionary;

import java.util.Objects;

/** One allowed value of a field: the wire value and its symbolic name ("1", "BUY"). */
public record EnumValue(String value, String description) {

  public EnumValue {
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(description, "description");
  }
}
