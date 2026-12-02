package io.turingfix.dictionary;

import java.util.List;
import java.util.Objects;

/** A named, reusable block of members (Instrument, Parties, ...). */
public record ComponentDef(String name, List<Member> members) {

  public ComponentDef {
    Objects.requireNonNull(name, "name");
    members = List.copyOf(members);
  }
}
