package io.turingfix.dictionary;

import java.util.List;
import java.util.Objects;

/**
 * Something that can appear in a message, component or group body: a field, a component or a
 * repeating group. References are by name; {@link DataDictionary} resolves them.
 */
public sealed interface Member {

  String name();

  boolean required();

  /** A field reference. */
  record Field(String name, boolean required) implements Member {
    public Field {
      Objects.requireNonNull(name, "name");
    }
  }

  /** A component reference. Its members are inlined wherever it is used. */
  record Component(String name, boolean required) implements Member {
    public Component {
      Objects.requireNonNull(name, "name");
    }
  }

  /**
   * A repeating group. {@code name} is the NumInGroup field; the first member is the delimiter
   * that starts every entry.
   */
  record Group(String name, boolean required, List<Member> members) implements Member {
    public Group {
      Objects.requireNonNull(name, "name");
      members = List.copyOf(members);
      if (members.isEmpty()) {
        throw new IllegalArgumentException("group " + name + " has no members");
      }
    }
  }
}
