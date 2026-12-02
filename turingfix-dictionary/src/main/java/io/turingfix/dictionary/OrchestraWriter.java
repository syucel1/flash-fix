package io.turingfix.dictionary;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * Writes a dictionary as an Orchestra 1.0 repository. The output only has the structural parts
 * (code sets, fields, components, groups, messages), which is what {@link OrchestraLoader} reads
 * back - {@code load(write(d))} gives a dictionary equal to {@code d}.
 *
 * <p>Useful for moving a QuickFIX-style dictionary, or a dialect, into Orchestra tooling.
 */
public final class OrchestraWriter {

  public static final String NAMESPACE = "http://fixprotocol.io/2020/orchestra/repository";

  private static final int HEADER_ID = 1024;
  private static final int TRAILER_ID = 1025;
  private static final int FIRST_COMPONENT_ID = 10_000;
  private static final int FIRST_GROUP_ID = 20_000;

  private final DataDictionary dictionary;
  private final XMLStreamWriter out;
  private int depth;

  private final Map<String, Integer> componentIds = new LinkedHashMap<>();
  private final List<PendingGroup> groups = new ArrayList<>();

  private record PendingGroup(int id, String name, Member.Group group) {}

  private OrchestraWriter(DataDictionary dictionary, XMLStreamWriter out) {
    this.dictionary = dictionary;
    this.out = out;
  }

  public static void write(DataDictionary dictionary, OutputStream stream) {
    try {
      XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(stream, "UTF-8");
      new OrchestraWriter(dictionary, xml).writeRepository();
      xml.flush();
      xml.close();
    } catch (XMLStreamException e) {
      throw new IllegalStateException("could not write Orchestra XML", e);
    }
  }

  private void writeRepository() throws XMLStreamException {
    int next = FIRST_COMPONENT_ID;
    for (ComponentDef c : dictionary.components()) {
      componentIds.put(c.name(), next++);
    }

    out.writeStartDocument("UTF-8", "1.0");
    newline();
    out.setPrefix("fixr", NAMESPACE);
    out.writeStartElement("fixr", "repository", NAMESPACE);
    out.writeNamespace("fixr", NAMESPACE);
    out.writeAttribute("name", dictionary.version().id());
    out.writeAttribute("version", versionString(dictionary.version()));
    depth++;

    writeCodeSets();
    writeFields();

    // components before messages, so group ids come out in a stable order
    open("components");
    writeComponent(HEADER_ID, OrchestraLoader.HEADER, dictionary.header());
    writeComponent(TRAILER_ID, OrchestraLoader.TRAILER, dictionary.trailer());
    for (ComponentDef c : dictionary.components()) {
      writeComponent(componentIds.get(c.name()), c.name(), c.members());
    }
    close();

    open("messages");
    for (MessageDef m : dictionary.messages()) {
      start("message");
      out.writeAttribute("name", m.name());
      out.writeAttribute("msgType", m.msgType());
      out.writeAttribute("category", m.isAdmin() ? "Session" : "Application");
      depth++;
      open("structure");
      ref("componentRef", HEADER_ID, true);
      writeRefs(m.name(), m.members());
      ref("componentRef", TRAILER_ID, true);
      close();
      close();
    }
    close();

    // groups were collected along the way; nested ones are appended while writing, so loop by index
    open("groups");
    for (int i = 0; i < groups.size(); i++) {
      PendingGroup g = groups.get(i);
      start("group");
      out.writeAttribute("id", Integer.toString(g.id()));
      out.writeAttribute("name", g.name());
      depth++;
      FieldDef count = dictionary.requireField(g.group().name());
      empty("numInGroup");
      out.writeAttribute("id", Integer.toString(count.tag()));
      writeRefs(g.name(), g.group().members());
      close();
    }
    close();

    depth--;
    newline();
    out.writeEndElement();
    newline();
    out.writeEndDocument();
  }

  private void writeCodeSets() throws XMLStreamException {
    open("codeSets");
    for (FieldDef f : dictionary.fields()) {
      if (!f.hasEnum()) {
        continue;
      }
      start("codeSet");
      out.writeAttribute("name", codeSetName(f));
      out.writeAttribute("id", Integer.toString(f.tag()));
      out.writeAttribute("type", f.type().name());
      depth++;
      for (EnumValue v : f.values()) {
        empty("code");
        out.writeAttribute("name", v.description());
        out.writeAttribute("value", v.value());
      }
      close();
    }
    close();
  }

  private void writeFields() throws XMLStreamException {
    open("fields");
    for (FieldDef f : dictionary.fields()) {
      empty("field");
      out.writeAttribute("id", Integer.toString(f.tag()));
      out.writeAttribute("name", f.name());
      out.writeAttribute("type", f.hasEnum() ? codeSetName(f) : f.type().name());
    }
    close();
  }

  private static String codeSetName(FieldDef f) {
    return f.name() + "CodeSet";
  }

  private void writeComponent(int id, String name, List<Member> members) throws XMLStreamException {
    start("component");
    out.writeAttribute("id", Integer.toString(id));
    out.writeAttribute("name", name);
    depth++;
    writeRefs(name, members);
    close();
  }

  private void writeRefs(String owner, List<Member> members) throws XMLStreamException {
    for (Member m : members) {
      switch (m) {
        case Member.Field f -> ref("fieldRef", dictionary.requireField(f.name()).tag(), f.required());
        case Member.Component c -> {
          Integer id = componentIds.get(c.name());
          if (id == null) {
            throw new IllegalStateException("unknown component " + c.name());
          }
          ref("componentRef", id, c.required());
        }
        case Member.Group g -> {
          // QuickFIX groups are anonymous; give each occurrence its own Orchestra group
          int id = FIRST_GROUP_ID + groups.size();
          groups.add(new PendingGroup(id, owner + "_" + g.name(), g));
          ref("groupRef", id, g.required());
        }
      }
    }
  }

  private void ref(String element, int id, boolean required) throws XMLStreamException {
    empty(element);
    out.writeAttribute("id", Integer.toString(id));
    if (required) {
      out.writeAttribute("presence", "required");
    }
  }

  static String versionString(Version v) {
    return v.type() + "." + v.major() + "." + v.minor() + (v.servicePack() > 0 ? "SP" + v.servicePack() : "");
  }

  // --- pretty printing; XMLStreamWriter has none -----------------------------------------

  private void open(String name) throws XMLStreamException {
    start(name);
    depth++;
  }

  private void start(String name) throws XMLStreamException {
    newline();
    out.writeStartElement("fixr", name, NAMESPACE);
  }

  private void empty(String name) throws XMLStreamException {
    newline();
    out.writeEmptyElement("fixr", name, NAMESPACE);
  }

  private void close() throws XMLStreamException {
    depth--;
    newline();
    out.writeEndElement();
  }

  private void newline() throws XMLStreamException {
    out.writeCharacters("\n" + "  ".repeat(Math.max(0, depth)));
  }
}
