package io.turingfix.dictionary.runtime;

/** One message type in a {@link CompiledDictionary}: its name, MsgType and body scope. */
public final class MessageLayout {

  private final String name;
  private final String msgType;
  private final boolean admin;
  private final Scope body;

  MessageLayout(String name, String msgType, boolean admin, Scope body) {
    this.name = name;
    this.msgType = msgType;
    this.admin = admin;
    this.body = body;
  }

  public String name() {
    return name;
  }

  public String msgType() {
    return msgType;
  }

  public boolean isAdmin() {
    return admin;
  }

  public Scope body() {
    return body;
  }

  @Override
  public String toString() {
    return name + "(" + msgType + ")";
  }
}
