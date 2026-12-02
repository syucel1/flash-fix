package io.turingfix.dictionary;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Consistency checks for a {@link DataDictionary}: dangling references, component cycles, groups
 * whose count field isn't a NumInGroup, repeated tags in one scope and enum values that can't be
 * right for their type.
 *
 * <p>Errors make a dictionary unusable (the code generator and the validator refuse it); warnings
 * are things real dictionaries do and that we tolerate.
 */
public final class DictionaryCheck {

  public enum Severity {
    WARNING,
    ERROR
  }

  /** One finding. {@code where} is a path like "message D/group NoAllocs". */
  public record Problem(Severity severity, String where, String message) {
    @Override
    public String toString() {
      return severity + " " + where + ": " + message;
    }
  }

  private final DataDictionary dictionary;
  private final List<Problem> problems = new ArrayList<>();

  private DictionaryCheck(DataDictionary dictionary) {
    this.dictionary = dictionary;
  }

  public static List<Problem> check(DataDictionary dictionary) {
    DictionaryCheck c = new DictionaryCheck(dictionary);
    c.run();
    return List.copyOf(c.problems);
  }

  /** Throws with every error listed if there is at least one; returns the warnings. */
  public static List<Problem> requireValid(DataDictionary dictionary) {
    List<Problem> all = check(dictionary);
    List<Problem> errors = all.stream().filter(p -> p.severity() == Severity.ERROR).toList();
    if (!errors.isEmpty()) {
      StringBuilder sb = new StringBuilder(dictionary.version() + " has " + errors.size() + " error(s):");
      for (Problem p : errors) {
        sb.append("\n  ").append(p);
      }
      throw new IllegalStateException(sb.toString());
    }
    return all;
  }

  private void run() {
    for (FieldDef f : dictionary.fields()) {
      checkEnum(f);
    }
    for (ComponentDef c : dictionary.components()) {
      checkCycle(c.name(), new ArrayList<>());
      checkMembers("component " + c.name(), c.members());
    }
    checkMembers("header", dictionary.header());
    checkMembers("trailer", dictionary.trailer());
    for (MessageDef m : dictionary.messages()) {
      String where = "message " + m.msgType();
      checkMembers(where, m.members());
      if (!hasCycle(m.members())) {
        checkScope(where, dictionary.expand(m.members()));
      }
    }
  }

  private void checkMembers(String where, List<Member> members) {
    for (Member m : members) {
      switch (m) {
        case Member.Field f -> {
          if (dictionary.field(f.name()) == null) {
            error(where, "unknown field " + f.name());
          }
        }
        case Member.Component c -> {
          if (dictionary.component(c.name()) == null) {
            error(where, "unknown component " + c.name());
          }
        }
        case Member.Group g -> {
          FieldDef count = dictionary.field(g.name());
          String inner = where + "/group " + g.name();
          if (count == null) {
            error(where, "unknown group count field " + g.name());
          } else if (count.type() != FieldType.NUMINGROUP) {
            // FIX 4.0-4.2 dictionaries type most NoXXX fields as INT
            warning(where, "group " + g.name() + " count field is " + count.type() + ", not NUMINGROUP");
          }
          if (!(g.members().get(0) instanceof Member.Field) && !(g.members().get(0) instanceof Member.Component)) {
            error(inner, "first member must be a field or component (the delimiter)");
          }
          checkMembers(inner, g.members());
        }
      }
    }
  }

  // Duplicate tags in one scope make a message ambiguous; groups are their own scope.
  private void checkScope(String where, List<Member> expanded) {
    Set<String> seen = new HashSet<>();
    for (Member m : expanded) {
      if (!seen.add(m.name())) {
        warning(where, m.name() + " appears more than once at the same level");
      }
      if (m instanceof Member.Group g) {
        checkScope(where + "/group " + g.name(), g.members());
      }
    }
    for (Member m : expanded) {
      FieldDef f = dictionary.field(m.name());
      if (f != null && f.type().isData() && !precededByLength(expanded, m)) {
        warning(where, "data field " + f.name() + " is not directly after its length field");
      }
    }
  }

  private boolean precededByLength(List<Member> scope, Member dataMember) {
    int i = scope.indexOf(dataMember);
    if (i <= 0) {
      return false;
    }
    FieldDef previous = dictionary.field(scope.get(i - 1).name());
    return previous != null && previous.type() == FieldType.LENGTH;
  }

  private boolean hasCycle(List<Member> members) {
    for (Member m : members) {
      if (m instanceof Member.Component c && dictionary.component(c.name()) == null) {
        return true; // reported already; can't expand
      }
      if (m instanceof Member.Component c && checkCycleQuietly(c.name(), new ArrayList<>())) {
        return true;
      }
      if (m instanceof Member.Group g && hasCycle(g.members())) {
        return true;
      }
    }
    return false;
  }

  private void checkCycle(String name, List<String> path) {
    if (checkCycleQuietly(name, path)) {
      error("component " + name, "cycle: " + String.join(" -> ", path));
    }
  }

  private boolean checkCycleQuietly(String name, List<String> path) {
    if (path.contains(name)) {
      path.add(name);
      return true;
    }
    ComponentDef c = dictionary.component(name);
    if (c == null) {
      return false;
    }
    path.add(name);
    boolean cycle = cycleIn(c.members(), path);
    if (!cycle) {
      path.remove(path.size() - 1);
    }
    return cycle;
  }

  private boolean cycleIn(List<Member> members, List<String> path) {
    for (Member m : members) {
      if (m instanceof Member.Component c && checkCycleQuietly(c.name(), path)) {
        return true;
      }
      if (m instanceof Member.Group g && cycleIn(g.members(), path)) {
        return true;
      }
    }
    return false;
  }

  private void checkEnum(FieldDef f) {
    String where = "field " + f.tag() + " " + f.name();
    Set<String> seen = new HashSet<>();
    for (EnumValue v : f.values()) {
      if (!seen.add(v.value())) {
        warning(where, "enum value " + v.value() + " listed twice");
      }
      switch (f.type().canonical()) {
        case CHAR -> {
          if (v.value().length() != 1) {
            warning(where, "CHAR enum value '" + v.value() + "' is not one character");
          }
        }
        case BOOLEAN -> {
          if (!v.value().equals("Y") && !v.value().equals("N")) {
            error(where, "BOOLEAN enum value must be Y or N: " + v.value());
          }
        }
        case INT, NUMINGROUP, LENGTH, SEQNUM, TAGNUM, DAYOFMONTH -> {
          if (!v.value().matches("-?\\d+")) {
            error(where, "integer enum value is not a number: " + v.value());
          }
        }
        default -> {}
      }
      if (v.value().indexOf('\u0001') >= 0) {
        error(where, "enum value contains SOH");
      } else if (f.type().isMultiValue() && v.value().indexOf(' ') >= 0) {
        error(where, "multi-value enum element contains a space: '" + v.value() + "'");
      }
    }
  }

  private void error(String where, String message) {
    problems.add(new Problem(Severity.ERROR, where, message));
  }

  private void warning(String where, String message) {
    problems.add(new Problem(Severity.WARNING, where, message));
  }
}
