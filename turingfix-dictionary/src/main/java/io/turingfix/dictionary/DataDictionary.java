package io.turingfix.dictionary;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * A complete, immutable FIX dictionary: fields, components, messages, header and trailer.
 *
 * <p>This is the intermediate representation everything else is built from - the code generator,
 * the runtime validation tables and the {@code .tfxd} files. It is built once at startup (or at
 * build time), so it favours clarity over speed and is never used on the hot path.
 *
 * <p>Two dictionaries are {@link #equals equal} when they have the same content, in the same
 * order. Loaders preserve file order, so equality is a good round-trip check.
 */
public final class DataDictionary {

  private final Version version;
  private final List<Member> header;
  private final List<Member> trailer;
  private final Map<Integer, FieldDef> fieldsByTag;
  private final Map<String, FieldDef> fieldsByName;
  private final Map<String, ComponentDef> components;
  private final Map<String, MessageDef> messagesByType;

  private DataDictionary(Builder b) {
    this.version = Objects.requireNonNull(b.version, "version");
    this.header = List.copyOf(b.header);
    this.trailer = List.copyOf(b.trailer);
    this.fieldsByTag = Collections.unmodifiableMap(new TreeMap<>(b.fieldsByTag));
    Map<String, FieldDef> byName = new LinkedHashMap<>();
    for (FieldDef f : b.fieldsByTag.values()) {
      FieldDef previous = byName.put(f.name(), f);
      if (previous != null) {
        throw new IllegalArgumentException(
            "field name " + f.name() + " used by tags " + previous.tag() + " and " + f.tag());
      }
    }
    this.fieldsByName = Collections.unmodifiableMap(byName);
    this.components = Collections.unmodifiableMap(new LinkedHashMap<>(b.components));
    this.messagesByType = Collections.unmodifiableMap(new LinkedHashMap<>(b.messages));
  }

  public static Builder builder(Version version) {
    return new Builder(version);
  }

  /** A builder pre-filled with this dictionary's content, for overlays and edits. */
  public Builder toBuilder() {
    Builder b = new Builder(version);
    b.header.addAll(header);
    b.trailer.addAll(trailer);
    b.fieldsByTag.putAll(fieldsByTag);
    b.components.putAll(components);
    b.messages.putAll(messagesByType);
    return b;
  }

  public Version version() {
    return version;
  }

  public List<Member> header() {
    return header;
  }

  public List<Member> trailer() {
    return trailer;
  }

  /** Fields ordered by tag. */
  public Collection<FieldDef> fields() {
    return fieldsByTag.values();
  }

  public FieldDef field(int tag) {
    return fieldsByTag.get(tag);
  }

  public FieldDef field(String name) {
    return fieldsByName.get(name);
  }

  /** Components in file order. */
  public Collection<ComponentDef> components() {
    return components.values();
  }

  public ComponentDef component(String name) {
    return components.get(name);
  }

  /** Messages in file order. */
  public Collection<MessageDef> messages() {
    return messagesByType.values();
  }

  public MessageDef message(String msgType) {
    return messagesByType.get(msgType);
  }

  public MessageDef messageByName(String name) {
    for (MessageDef m : messagesByType.values()) {
      if (m.name().equals(name)) {
        return m;
      }
    }
    return null;
  }

  /** The field a member names, or a clear error if the dictionary doesn't define it. */
  public FieldDef requireField(String name) {
    FieldDef f = fieldsByName.get(name);
    if (f == null) {
      throw new IllegalStateException("unknown field " + name + " in " + version);
    }
    return f;
  }

  /**
   * Inlines every component reference, recursively, so the result holds only fields and groups
   * (whose members are expanded too). A field inside an optional component becomes optional.
   */
  public List<Member> expand(List<Member> members) {
    List<Member> out = new ArrayList<>();
    expandInto(members, true, out, 0);
    return out;
  }

  private void expandInto(List<Member> members, boolean parentRequired, List<Member> out, int depth) {
    if (depth > 64) {
      throw new IllegalStateException("component nesting too deep (cycle?)");
    }
    for (Member m : members) {
      boolean required = parentRequired && m.required();
      switch (m) {
        case Member.Field f -> out.add(new Member.Field(f.name(), required));
        case Member.Component c -> {
          ComponentDef def = components.get(c.name());
          if (def == null) {
            throw new IllegalStateException("unknown component " + c.name() + " in " + version);
          }
          expandInto(def.members(), required, out, depth + 1);
        }
        case Member.Group g -> {
          List<Member> inner = new ArrayList<>();
          expandInto(g.members(), true, inner, depth + 1);
          out.add(new Member.Group(g.name(), required, inner));
        }
      }
    }
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof DataDictionary d
        && version.equals(d.version)
        && header.equals(d.header)
        && trailer.equals(d.trailer)
        && List.copyOf(fieldsByTag.values()).equals(List.copyOf(d.fieldsByTag.values()))
        && List.copyOf(components.values()).equals(List.copyOf(d.components.values()))
        && List.copyOf(messagesByType.values()).equals(List.copyOf(d.messagesByType.values()));
  }

  @Override
  public int hashCode() {
    return Objects.hash(version, fieldsByTag.size(), components.size(), messagesByType.size());
  }

  @Override
  public String toString() {
    return "DataDictionary["
        + version
        + ", "
        + fieldsByTag.size()
        + " fields, "
        + components.size()
        + " components, "
        + messagesByType.size()
        + " messages]";
  }

  /** Mutable builder. Later definitions of the same tag, component or message replace earlier ones. */
  public static final class Builder {

    private final Version version;
    private final List<Member> header = new ArrayList<>();
    private final List<Member> trailer = new ArrayList<>();
    private final Map<Integer, FieldDef> fieldsByTag = new LinkedHashMap<>();
    private final Map<String, ComponentDef> components = new LinkedHashMap<>();
    private final Map<String, MessageDef> messages = new LinkedHashMap<>();

    private Builder(Version version) {
      this.version = version;
    }

    public Builder header(List<Member> members) {
      header.clear();
      header.addAll(members);
      return this;
    }

    public Builder trailer(List<Member> members) {
      trailer.clear();
      trailer.addAll(members);
      return this;
    }

    public Builder field(FieldDef field) {
      fieldsByTag.put(field.tag(), field);
      return this;
    }

    public Builder component(ComponentDef component) {
      components.put(component.name(), component);
      return this;
    }

    public Builder message(MessageDef message) {
      messages.put(message.msgType(), message);
      return this;
    }

    public FieldDef field(int tag) {
      return fieldsByTag.get(tag);
    }

    public ComponentDef component(String name) {
      return components.get(name);
    }

    public MessageDef message(String msgType) {
      return messages.get(msgType);
    }

    public List<Member> header() {
      return header;
    }

    public List<Member> trailer() {
      return trailer;
    }

    public DataDictionary build() {
      return new DataDictionary(this);
    }
  }
}
