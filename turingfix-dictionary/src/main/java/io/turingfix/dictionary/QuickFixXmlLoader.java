package io.turingfix.dictionary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads QuickFIX / QuickFIX/J data dictionary XML ({@code FIX44.xml} and friends) with StAX.
 *
 * <pre>{@code
 * <fix type="FIX" major="4" minor="4" servicepack="0">
 *   <header> members </header>
 *   <messages> <message name=".." msgtype=".." msgcat="admin|app"> members </message> </messages>
 *   <trailer> members </trailer>
 *   <components> <component name=".."> members </component> </components>
 *   <fields> <field number=".." name=".." type=".."> <value enum=".." description=".."/> </field> </fields>
 * </fix>
 * }</pre>
 *
 * Members are {@code <field name required/>}, {@code <component name required/>} and {@code <group
 * name required> members </group>}. The loader doesn't check references - that's {@link
 * DictionaryCheck}'s job - so a partial file (a dialect overlay) loads fine on its own.
 */
public final class QuickFixXmlLoader {

  private static final XMLInputFactory FACTORY = newFactory();

  private final String source;
  private XMLStreamReader xml;

  private QuickFixXmlLoader(String source) {
    this.source = source;
  }

  public static DataDictionary load(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return load(in, file.toString());
    }
  }

  public static DataDictionary load(InputStream in, String source) {
    return new QuickFixXmlLoader(source).read(in);
  }

  private static XMLInputFactory newFactory() {
    XMLInputFactory f = XMLInputFactory.newFactory();
    // dictionaries are plain files; no DTDs, no external entities
    f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
    f.setProperty(XMLInputFactory.IS_COALESCING, true);
    return f;
  }

  private DataDictionary read(InputStream in) {
    try {
      xml = FACTORY.createXMLStreamReader(in);
      try {
        return readDocument();
      } finally {
        xml.close();
      }
    } catch (XMLStreamException e) {
      int line = e.getLocation() == null ? -1 : e.getLocation().getLineNumber();
      throw new DictionaryFormatException(source, line, "bad XML: " + e.getMessage(), e);
    }
  }

  private DataDictionary readDocument() throws XMLStreamException {
    nextStart();
    if (!xml.getLocalName().equals("fix")) {
      throw fail("expected <fix>, found <" + xml.getLocalName() + ">");
    }
    Version version =
        new Version(
            attr("type", "FIX"),
            intAttr("major", 0),
            intAttr("minor", 0),
            intAttr("servicepack", 0));
    DataDictionary.Builder b = DataDictionary.builder(version);

    while (nextChildOf("fix")) {
      switch (xml.getLocalName()) {
        case "header" -> b.header(readMembers("header"));
        case "trailer" -> b.trailer(readMembers("trailer"));
        case "messages" -> {
          while (nextChildOf("messages")) {
            expect("message");
            String name = requiredAttr("name");
            String msgType = requiredAttr("msgtype");
            MessageDef.Category cat = MessageDef.Category.parse(attr("msgcat", "app"));
            b.message(new MessageDef(name, msgType, cat, readMembers("message")));
          }
        }
        case "components" -> {
          while (nextChildOf("components")) {
            expect("component");
            String name = requiredAttr("name");
            b.component(new ComponentDef(name, readMembers("component")));
          }
        }
        case "fields" -> {
          while (nextChildOf("fields")) {
            expect("field");
            b.field(readField());
          }
        }
        default -> skipElement();
      }
    }
    return b.build();
  }

  private FieldDef readField() throws XMLStreamException {
    int tag = intAttr("number", -1);
    String name = requiredAttr("name");
    String typeName = requiredAttr("type");
    FieldType type = FieldType.parse(typeName);
    if (type == null) {
      throw fail("field " + name + " has unknown type " + typeName);
    }
    if (tag <= 0) {
      throw fail("field " + name + " has no valid number");
    }
    List<EnumValue> values = new ArrayList<>();
    while (nextChildOf("field")) {
      expect("value");
      values.add(new EnumValue(requiredAttr("enum"), attr("description", "")));
      skipElement();
    }
    return new FieldDef(tag, name, type, values);
  }

  private List<Member> readMembers(String parent) throws XMLStreamException {
    List<Member> members = new ArrayList<>();
    while (nextChildOf(parent)) {
      String kind = xml.getLocalName();
      String name = requiredAttr("name");
      boolean required = isYes(attr("required", "N"));
      switch (kind) {
        case "field" -> {
          members.add(new Member.Field(name, required));
          skipElement();
        }
        case "component" -> {
          members.add(new Member.Component(name, required));
          skipElement();
        }
        case "group" -> {
          List<Member> inner = readMembers("group");
          if (inner.isEmpty()) {
            throw fail("group " + name + " is empty");
          }
          members.add(new Member.Group(name, required, inner));
        }
        default -> throw fail("unexpected <" + kind + "> in <" + parent + ">");
      }
    }
    return members;
  }

  private static boolean isYes(String s) {
    return s.equalsIgnoreCase("Y") || s.equalsIgnoreCase("YES") || s.equalsIgnoreCase("true");
  }

  // --- StAX plumbing -------------------------------------------------------------------

  private final Deque<String> open = new ArrayDeque<>();

  private void nextStart() throws XMLStreamException {
    while (xml.hasNext()) {
      if (xml.next() == XMLStreamConstants.START_ELEMENT) {
        return;
      }
    }
    throw fail("empty document");
  }

  /**
   * Moves to the next child element of {@code parent}. Returns false when the parent's end tag
   * is reached. Text and comments are skipped.
   */
  private boolean nextChildOf(String parent) throws XMLStreamException {
    while (xml.hasNext()) {
      int event = xml.next();
      if (event == XMLStreamConstants.START_ELEMENT) {
        return true;
      }
      if (event == XMLStreamConstants.END_ELEMENT) {
        if (xml.getLocalName().equals(parent)) {
          return false;
        }
        // end of a child we didn't descend into (an empty element); keep going
      }
    }
    throw fail("unexpected end of file inside <" + parent + ">");
  }

  /** Skips the current element and everything inside it. */
  private void skipElement() throws XMLStreamException {
    int depth = 1;
    while (depth > 0 && xml.hasNext()) {
      int event = xml.next();
      if (event == XMLStreamConstants.START_ELEMENT) {
        depth++;
      } else if (event == XMLStreamConstants.END_ELEMENT) {
        depth--;
      }
    }
  }

  private void expect(String element) {
    if (!xml.getLocalName().equals(element)) {
      throw fail("expected <" + element + ">, found <" + xml.getLocalName() + ">");
    }
  }

  private String attr(String name, String defaultValue) {
    String v = xml.getAttributeValue(null, name);
    return v == null ? defaultValue : v;
  }

  private String requiredAttr(String name) {
    String v = xml.getAttributeValue(null, name);
    if (v == null) {
      throw fail("<" + xml.getLocalName() + "> has no " + name + " attribute");
    }
    return v;
  }

  private int intAttr(String name, int defaultValue) {
    String v = xml.getAttributeValue(null, name);
    if (v == null || v.isBlank()) {
      return defaultValue;
    }
    try {
      return Integer.parseInt(v.trim());
    } catch (NumberFormatException e) {
      throw fail(name + " is not a number: " + v);
    }
  }

  private DictionaryFormatException fail(String message) {
    return new DictionaryFormatException(source, xml.getLocation().getLineNumber(), message);
  }
}
