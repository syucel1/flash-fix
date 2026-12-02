package io.turingfix.dictionary;

import java.util.List;
import java.util.Objects;

/** A message type: name, MsgType(35) value, admin/app category and its body members. */
public record MessageDef(String name, String msgType, Category category, List<Member> members) {

  public enum Category {
    ADMIN,
    APP;

    public static Category parse(String s) {
      return "admin".equalsIgnoreCase(s) || "Session".equalsIgnoreCase(s) ? ADMIN : APP;
    }
  }

  public MessageDef {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(msgType, "msgType");
    Objects.requireNonNull(category, "category");
    members = List.copyOf(members);
  }

  public boolean isAdmin() {
    return category == Category.ADMIN;
  }
}
