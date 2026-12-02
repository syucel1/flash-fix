package io.turingfix.dictionary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads a FIX Orchestra repository (Orchestra 1.0 and later) into the same IR the QuickFIX loader
 * produces.
 *
 * <p>Only the structural part is used: datatypes, code sets, fields, components, groups and
 * messages. Rules, scenarios, workflow, annotations and encodings are skipped. Mapping:
 *
 * <ul>
 *   <li>the {@code StandardHeader} / {@code StandardTrailer} components become the header and
 *       trailer, and message references to them are dropped (QuickFIX dictionaries don't list them
 *       per message either);
 *   <li>a field whose {@code type} names a code set gets that set's datatype and its codes as
 *       enum values (code {@code name} becomes the description);
 *   <li>a {@code groupRef} becomes an inline {@link Member.Group} named after its NumInGroup field;
 *   <li>presence {@code required} is required, {@code forbidden} and {@code ignored} members are
 *       left out, anything else is optional.
 * </ul>
 *
 * Elements are matched by local name, so both the 2020 namespace and later ones load.
 */
public final class OrchestraLoader {

  static final String HEADER = "StandardHeader";
  static final String TRAILER = "StandardTrailer";

  private static final XMLInputFactory FACTORY = newFactory();

  private final String source;
  private XMLStreamReader xml;

  // raw entities, resolved once everything is read (references may point forward)
  private record RawField(int id, String name, String type) {}

  private record RawRef(String kind, int id, String presence) {}

  private record RawCodeSet(String name, String type, List<EnumValue> codes) {}

  private record RawGroup(int id, String name, int numInGroupId, List<RawRef> refs) {}

  private record RawComponent(int id, String name, List<RawRef> refs) {}

  private record RawMessage(String name, String msgType, String category, List<RawRef> refs) {}

  private final Map<String, RawCodeSet> codeSets = new LinkedHashMap<>();
  private final List<RawField> fields = new ArrayList<>();
  private final Map<Integer, RawGroup> groups = new LinkedHashMap<>();
  private final Map<Integer, RawComponent> components = new LinkedHashMap<>();
  private final List<RawMessage> messages = new ArrayList<>();
  private String versionText = "FIX.Latest";

  private OrchestraLoader(String source) {
    this.source = source;
  }

  public static DataDictionary load(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return load(in, file.toString());
    }
  }

  public static DataDictionary load(InputStream in, String source) {
    OrchestraLoader loader = new OrchestraLoader(source);
    try {
      loader.xml = FACTORY.createXMLStreamReader(in);
      try {
        loader.readRepository();
      } finally {
        loader.xml.close();
      }
    } catch (XMLStreamException e) {
      int line = e.getLocation() == null ? -1 : e.getLocation().getLineNumber();
      throw new DictionaryFormatException(source, line, "bad XML: " + e.getMessage(), e);
    }
    return loader.resolve();
  }

  private static XMLInputFactory newFactory() {
    XMLInputFactory f = XMLInputFactory.newFactory();
    f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
    f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
    return f;
  }

  // --- reading -------------------------------------------------------------------------

  private void readRepository() throws XMLStreamException {
    if (!nextStart() || !xml.getLocalName().equals("repository")) {
      throw fail("expected <repository>");
    }
    String v = attr("version");
    if (v != null && !v.isBlank()) {
      versionText = v;
    }
    while (nextChildOf("repository")) {
      switch (xml.getLocalName()) {
        case "codeSets" -> {
          while (nextChildOf("codeSets")) {
            if (xml.getLocalName().equals("codeSet")) {
              readCodeSet();
            } else {
              skip();
            }
          }
        }
        case "fields" -> {
          while (nextChildOf("fields")) {
            if (xml.getLocalName().equals("field")) {
              fields.add(new RawField(intAttr("id"), required("name"), required("type")));
            }
            skip();
          }
        }
        case "components" -> {
          while (nextChildOf("components")) {
            if (xml.getLocalName().equals("component")) {
              int id = intAttr("id");
              String name = required("name");
              components.put(id, new RawComponent(id, name, readRefs("component", null)));
            } else {
              skip();
            }
          }
        }
        case "groups" -> {
          while (nextChildOf("groups")) {
            if (xml.getLocalName().equals("group")) {
              int id = intAttr("id");
              String name = required("name");
              int[] numInGroup = {-1};
              List<RawRef> refs = readRefs("group", numInGroup);
              if (numInGroup[0] < 0) {
                throw fail("group " + name + " has no numInGroup");
              }
              groups.put(id, new RawGroup(id, name, numInGroup[0], refs));
            } else {
              skip();
            }
          }
        }
        case "messages" -> {
          while (nextChildOf("messages")) {
            if (xml.getLocalName().equals("message")) {
              readMessage();
            } else {
              skip();
            }
          }
        }
        default -> skip();
      }
    }
  }

  private void readCodeSet() throws XMLStreamException {
    String name = required("name");
    String type = required("type");
    List<EnumValue> codes = new ArrayList<>();
    while (nextChildOf("codeSet")) {
      if (xml.getLocalName().equals("code")) {
        String codeName = attr("name");
        codes.add(new EnumValue(required("value"), codeName == null ? "" : codeName));
      }
      skip();
    }
    codeSets.put(name, new RawCodeSet(name, type, codes));
  }

  private void readMessage() throws XMLStreamException {
    String name = required("name");
    String msgType = required("msgType");
    String category = attr("category");
    List<RawRef> refs = new ArrayList<>();
    while (nextChildOf("message")) {
      if (xml.getLocalName().equals("structure")) {
        refs = readRefs("structure", null);
      } else {
        skip();
      }
    }
    messages.add(new RawMessage(name, msgType, category == null ? "" : category, refs));
  }

  // fieldRef / componentRef / groupRef children; numInGroup captured for groups
  private List<RawRef> readRefs(String parent, int[] numInGroup) throws XMLStreamException {
    List<RawRef> refs = new ArrayList<>();
    while (nextChildOf(parent)) {
      String kind = xml.getLocalName();
      switch (kind) {
        case "fieldRef", "componentRef", "groupRef" -> {
          String presence = attr("presence");
          refs.add(new RawRef(kind, intAttr("id"), presence == null ? "optional" : presence));
        }
        case "numInGroup" -> {
          if (numInGroup != null) {
            numInGroup[0] = intAttr("id");
          }
        }
        default -> {}
      }
      skip();
    }
    return refs;
  }

  // --- resolving -----------------------------------------------------------------------

  private DataDictionary resolve() {
    DataDictionary.Builder b = DataDictionary.builder(Version.parse(versionText));
    Map<Integer, String> fieldNames = new HashMap<>();
    for (RawField f : fields) {
      fieldNames.put(f.id(), f.name());
      RawCodeSet codeSet = codeSets.get(f.type());
      String typeName = codeSet == null ? f.type() : codeSet.type();
      FieldType type = FieldType.parse(typeName);
      if (type == null) {
        throw new DictionaryFormatException(source, -1, "field " + f.name() + " has unknown type " + typeName);
      }
      b.field(new FieldDef(f.id(), f.name(), type, codeSet == null ? List.of() : codeSet.codes()));
    }
    for (RawComponent c : components.values()) {
      List<Member> members = members(c.refs(), fieldNames, 0);
      switch (c.name()) {
        case HEADER -> b.header(members);
        case TRAILER -> b.trailer(members);
        default -> b.component(new ComponentDef(c.name(), members));
      }
    }
    for (RawMessage m : messages) {
      b.message(
          new MessageDef(
              m.name(), m.msgType(), MessageDef.Category.parse(m.category()), members(m.refs(), fieldNames, 0)));
    }
    return b.build();
  }

  private List<Member> members(List<RawRef> refs, Map<Integer, String> fieldNames, int depth) {
    if (depth > 32) {
      throw new DictionaryFormatException(source, -1, "groups nested too deep (cycle?)");
    }
    List<Member> out = new ArrayList<>();
    for (RawRef r : refs) {
      if (r.presence().equals("forbidden") || r.presence().equals("ignored")) {
        continue;
      }
      boolean required = r.presence().equals("required");
      switch (r.kind()) {
        case "fieldRef" -> out.add(new Member.Field(nameOf(fieldNames, r.id(), "field"), required));
        case "componentRef" -> {
          RawComponent c = components.get(r.id());
          if (c == null) {
            throw new DictionaryFormatException(source, -1, "unknown component id " + r.id());
          }
          if (!c.name().equals(HEADER) && !c.name().equals(TRAILER)) {
            out.add(new Member.Component(c.name(), required));
          }
        }
        case "groupRef" -> {
          RawGroup g = groups.get(r.id());
          if (g == null) {
            throw new DictionaryFormatException(source, -1, "unknown group id " + r.id());
          }
          String count = nameOf(fieldNames, g.numInGroupId(), "numInGroup field");
          out.add(new Member.Group(count, required, members(g.refs(), fieldNames, depth + 1)));
        }
        default -> throw new IllegalStateException(r.kind());
      }
    }
    return out;
  }

  private String nameOf(Map<Integer, String> fieldNames, int id, String what) {
    String name = fieldNames.get(id);
    if (name == null) {
      throw new DictionaryFormatException(source, -1, "unknown " + what + " id " + id);
    }
    return name;
  }

  // --- StAX plumbing -------------------------------------------------------------------

  private boolean nextStart() throws XMLStreamException {
    while (xml.hasNext()) {
      if (xml.next() == XMLStreamConstants.START_ELEMENT) {
        return true;
      }
    }
    return false;
  }

  private boolean nextChildOf(String parent) throws XMLStreamException {
    while (xml.hasNext()) {
      int event = xml.next();
      if (event == XMLStreamConstants.START_ELEMENT) {
        return true;
      }
      if (event == XMLStreamConstants.END_ELEMENT && xml.getLocalName().equals(parent)) {
        return false;
      }
    }
    throw fail("unexpected end of file inside <" + parent + ">");
  }

  /** Skips to the end of the current element (no-op if it's already at its end tag). */
  private void skip() throws XMLStreamException {
    if (xml.getEventType() != XMLStreamConstants.START_ELEMENT) {
      return;
    }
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

  private String attr(String name) {
    return xml.getAttributeValue(null, name);
  }

  private String required(String name) {
    String v = attr(name);
    if (v == null) {
      throw fail("<" + xml.getLocalName() + "> has no " + name + " attribute");
    }
    return v;
  }

  private int intAttr(String name) {
    String v = required(name);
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
