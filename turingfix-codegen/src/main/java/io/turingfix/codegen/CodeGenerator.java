package io.turingfix.codegen;

import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.DataDictionary;
import io.turingfix.dictionary.DictionaryCheck;
import io.turingfix.dictionary.EnumValue;
import io.turingfix.dictionary.FieldDef;
import io.turingfix.dictionary.FieldType;
import io.turingfix.dictionary.Member;
import io.turingfix.dictionary.MessageDef;
import io.turingfix.dictionary.OrchestraLoader;
import io.turingfix.dictionary.QuickFixXmlLoader;
import io.turingfix.dictionary.Version;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Generates Java sources from a dictionary: tag constants, enum values, one decoder and one
 * encoder per message (with nested classes for repeating groups), a handler interface and a
 * dispatcher.
 *
 * <pre>
 * java -m io.turingfix.codegen/io.turingfix.codegen.CodeGenerator \
 *     --dictionary FIX44 --package com.acme.fix44 --out build/generated
 *
 * options:
 *   --dictionary FIX44|FIX50SP2|...|path.xml   QuickFIX XML (or Orchestra with --orchestra)
 *   --transport FIXT11|path.xml               header, trailer and session messages for FIX 5.x
 *   --overlay path.xml                         dialect to merge on top (repeatable)
 *   --orchestra                                the --dictionary file is an Orchestra repository
 *   --package com.acme.fix                     target package
 *   --prefix Acme                              class name prefix (default from the version: Fix44)
 *   --out dir                                  source root to write into
 * </pre>
 *
 * Output is deterministic (dictionary order), so regenerating an unchanged dictionary gives an
 * identical tree.
 */
public final class CodeGenerator {

  private static final String GENERATED = "@Generated(\"io.turingfix.codegen.CodeGenerator\")";

  private final DataDictionary dictionary;
  private final DataDictionary transport;
  private final String pkg;
  private final String prefix;
  private final Map<String, String> files = new LinkedHashMap<>();

  // Group classes are shared: one class per distinct group shape across all messages, named after
  // the NumInGroup field (NoPartyIDs, NoPartyIDs2, ...). Without this FIX 5.0 SP2 generates
  // millions of lines of identical nested classes.
  private final Map<Member.Group, String> groupClasses = new LinkedHashMap<>();
  private final Map<String, Integer> groupNameUse = new java.util.HashMap<>();
  private final List<Member.Group> groupOrder = new ArrayList<>();

  /**
   * @param dictionary the application dictionary (for FIX 4.x, the whole thing)
   * @param transport FIXT 1.1 for FIX 5.x, else null (or the same dictionary)
   */
  public CodeGenerator(DataDictionary dictionary, DataDictionary transport, String pkg, String prefix) {
    DictionaryCheck.requireValid(dictionary);
    this.dictionary = dictionary;
    this.transport = transport == null ? dictionary : transport;
    this.pkg = pkg;
    this.prefix = prefix == null ? Names.prefix(dictionary.version().id()) : prefix;
  }

  /** Generates everything in memory: relative path ("com/acme/Fix44Tags.java") to source. */
  public Map<String, String> generate() {
    files.clear();
    groupClasses.clear();
    groupNameUse.clear();
    groupOrder.clear();
    tags();
    values();
    headerBase();
    encoderBase();
    List<MessageDef> messages = allMessages();
    for (MessageDef m : messages) {
      decoder(m);
      encoder(m);
    }
    // emitting a group registers its nested groups, so the list grows while we walk it
    for (int i = 0; i < groupOrder.size(); i++) {
      groupDecoderFile(groupOrder.get(i));
      groupEncoderFile(groupOrder.get(i));
    }
    handler(messages);
    dispatcher(messages);
    return files;
  }

  /** Writes the generated tree under {@code sourceRoot}; returns the number of files. */
  public int writeTo(Path sourceRoot) throws IOException {
    Map<String, String> generated = generate();
    for (Map.Entry<String, String> e : generated.entrySet()) {
      Path file = sourceRoot.resolve(e.getKey());
      Files.createDirectories(file.getParent());
      byte[] bytes = e.getValue().getBytes(StandardCharsets.UTF_8);
      // leave unchanged files alone so incremental compilation stays incremental
      if (!Files.exists(file) || !java.util.Arrays.equals(Files.readAllBytes(file), bytes)) {
        Files.write(file, bytes);
      }
    }
    return generated.size();
  }

  // session messages from the transport, application messages from the dictionary
  private List<MessageDef> allMessages() {
    Map<String, MessageDef> byType = new LinkedHashMap<>();
    if (transport != dictionary) {
      transport.messages().forEach(m -> byType.put(m.msgType(), m));
    }
    dictionary.messages().forEach(m -> byType.put(m.msgType(), m));
    return new ArrayList<>(byType.values());
  }

  private FieldDef field(String name) {
    FieldDef f = dictionary.field(name);
    return f != null ? f : transport.requireField(name);
  }

  private List<Member> expand(DataDictionary owner, List<Member> members) {
    return owner.expand(members);
  }

  private DataDictionary ownerOf(MessageDef m) {
    return dictionary.message(m.msgType()) == m ? dictionary : transport;
  }

  private JavaWriter file(String... imports) {
    JavaWriter w = new JavaWriter();
    w.line("// Generated by TuringFix from " + dictionary.version() + ". Do not edit.");
    w.line("package " + pkg + ";");
    w.line();
    for (String i : imports) {
      w.line("import " + i + ";");
    }
    if (imports.length > 0) {
      w.line();
    }
    return w;
  }

  private void put(String className, JavaWriter w) {
    files.put(pkg.replace('.', '/') + "/" + className + ".java", w.toString());
  }

  // --- tags and values -------------------------------------------------------------------

  private void tags() {
    String cls = prefix + "Tags";
    JavaWriter w = file("javax.annotation.processing.Generated");
    w.javadoc("Tag numbers of every field in " + dictionary.version() + ".");
    w.line(GENERATED);
    w.open("public final class " + cls + " {");
    w.line();
    for (FieldDef f : allFields()) {
      w.line("public static final int " + Names.constant(f.name()) + " = " + f.tag() + ";");
    }
    w.line();
    w.line("private " + cls + "() {}");
    w.close();
    put(cls, w);
  }

  private List<FieldDef> allFields() {
    Map<Integer, FieldDef> byTag = new java.util.TreeMap<>();
    transport.fields().forEach(f -> byTag.put(f.tag(), f));
    dictionary.fields().forEach(f -> byTag.put(f.tag(), f));
    // two tags can share a constant name after mangling only if the dictionary is odd; keep the first
    Set<String> names = new HashSet<>();
    List<FieldDef> out = new ArrayList<>();
    for (FieldDef f : byTag.values()) {
      if (names.add(Names.constant(f.name()))) {
        out.add(f);
      }
    }
    return out;
  }

  private void values() {
    String cls = prefix + "Values";
    JavaWriter w = file("javax.annotation.processing.Generated");
    w.javadoc("Enumerated values, one nested class per field. CHAR fields give {@code char} constants.");
    w.line(GENERATED);
    w.open("public final class " + cls + " {");
    w.line();
    w.line("private " + cls + "() {}");
    for (FieldDef f : allFields()) {
      if (!f.hasEnum() || f.type() == FieldType.BOOLEAN) {
        continue;
      }
      w.line();
      w.javadoc(f.name() + "(" + f.tag() + "), " + f.type() + ".");
      w.open("public static final class " + Names.type(f.name()) + " {");
      Set<String> used = new HashSet<>();
      for (EnumValue v : f.values()) {
        String name = Names.enumConstant(v.description(), v.value());
        if (!used.add(name)) {
          // same description twice (it happens in the 5.0 dictionaries): tell them apart by value
          name = name + "_" + Names.enumConstant(v.value(), v.value()).replaceFirst("^V_", "");
          if (!used.add(name)) {
            continue;
          }
        }
        w.line("public static final " + valueConstant(f, v.value(), name));
      }
      w.line();
      w.line("private " + Names.type(f.name()) + "() {}");
      w.close();
    }
    w.close();
    put(cls, w);
  }

  private static String valueConstant(FieldDef f, String value, String name) {
    FieldType t = f.type().canonical();
    if (t == FieldType.CHAR && value.length() == 1) {
      char c = value.charAt(0);
      String literal = c == '\'' ? "'\\''" : c == '\\' ? "'\\\\'" : "'" + c + "'";
      return "char " + name + " = " + literal + ";";
    }
    if (t.kind() == FieldType.Kind.INTEGER && value.matches("-?\\d{1,9}")) {
      return "int " + name + " = " + value + ";";
    }
    return "String " + name + " = " + Names.javaString(value) + ";";
  }

  // --- decoders ------------------------------------------------------------------------------

  private void headerBase() {
    String cls = prefix + "Decoder";
    JavaWriter w =
        file(
            "io.turingfix.core.number.Decimal",
            "io.turingfix.dictionary.codec.AbstractDecoder",
            "javax.annotation.processing.Generated");
    w.javadoc("Base of all " + dictionary.version() + " decoders: standard header and trailer getters.");
    w.line(GENERATED);
    w.open("public abstract class " + cls + " extends AbstractDecoder {");
    w.line();
    w.line("protected " + cls + "() {}");
    for (Member m : headerAndTrailer()) {
      if (m instanceof Member.Field f) {
        w.line();
        getter(w, field(f.name()));
      }
    }
    w.close();
    put(cls, w);
  }

  private List<Member> headerAndTrailer() {
    List<Member> all = new ArrayList<>(transport.expand(transport.header()));
    all.addAll(transport.expand(transport.trailer()));
    return all;
  }

  private Set<String> headerNames() {
    Set<String> names = new HashSet<>();
    for (Member m : headerAndTrailer()) {
      names.add(m.name());
    }
    return names;
  }

  private void decoder(MessageDef m) {
    String cls = Names.type(m.name()) + "Decoder";
    List<Member> body = expand(ownerOf(m), m.members());
    JavaWriter w = file("io.turingfix.core.number.Decimal", "javax.annotation.processing.Generated");
    w.javadoc(m.name() + " (MsgType " + m.msgType() + "), " + (m.isAdmin() ? "session" : "application") + " message.");
    w.line(GENERATED);
    w.open("public final class " + cls + " extends " + prefix + "Decoder {");
    w.line();
    w.line("public static final String MSG_TYPE = " + Names.javaString(m.msgType()) + ";");
    List<Member.Group> groups = groupsOf(body);
    for (Member.Group g : groups) {
      String gc = groupClass(g) + "Decoder";
      w.line("private final " + gc + " " + Names.method(g.name()) + " = new " + gc + "();");
    }
    w.line();
    w.line("@Override");
    w.open("public String msgType() {");
    w.line("return MSG_TYPE;");
    w.close();
    if (!groups.isEmpty()) {
      w.line();
      w.line("@Override");
      w.open("protected void onWrap() {");
      for (Member.Group g : groups) {
        w.line(Names.method(g.name()) + ".bindTo(reader);");
      }
      w.close();
    }
    Set<String> skip = headerNames();
    for (Member mem : unique(body)) {
      if (skip.contains(mem.name())) {
        continue;
      }
      w.line();
      if (mem instanceof Member.Group g) {
        groupAccessor(w, g);
      } else {
        getter(w, field(mem.name()));
      }
    }
    w.close();
    put(cls, w);
  }

  private static List<Member> unique(List<Member> members) {
    Set<String> seen = new HashSet<>();
    List<Member> out = new ArrayList<>();
    for (Member m : members) {
      if (seen.add(m.name())) {
        out.add(m);
      }
    }
    return out;
  }

  private static List<Member.Group> groupsOf(List<Member> members) {
    List<Member.Group> out = new ArrayList<>();
    for (Member m : unique(members)) {
      if (m instanceof Member.Group g) {
        out.add(g);
      }
    }
    return out;
  }

  /** Class name (without Decoder/Encoder) for a group shape, registering it if new. */
  private String groupClass(Member.Group g) {
    String name = groupClasses.get(g);
    if (name == null) {
      String base = Names.type(g.name());
      int n = groupNameUse.merge(base, 1, Integer::sum);
      name = n == 1 ? base : base + n;
      groupClasses.put(g, name);
      groupOrder.add(g);
    }
    return name;
  }

  private void groupAccessor(JavaWriter w, Member.Group g) {
    String gc = groupClass(g) + "Decoder";
    String name = Names.method(g.name());
    w.javadoc(g.name() + "(" + field(g.name()).tag() + ") repeating group.");
    w.open("public " + gc + " " + name + "() {");
    w.line("return " + name + ";");
    w.close();
  }

  private void groupDecoderFile(Member.Group g) {
    String gc = groupClass(g) + "Decoder";
    List<Member.Group> nested = groupsOf(g.members());
    JavaWriter w =
        file(
            "io.turingfix.core.number.Decimal",
            "io.turingfix.dictionary.codec.AbstractGroupDecoder",
            "io.turingfix.dictionary.codec.FieldReader",
            "io.turingfix.dictionary.runtime.MessageStructure",
            "javax.annotation.processing.Generated");
    w.javadoc(g.name() + "(" + field(g.name()).tag() + ") repeating group, delimiter " + g.members().get(0).name() + ".");
    w.line(GENERATED);
    w.open("public final class " + gc + " extends AbstractGroupDecoder {");
    w.line();
    for (Member.Group n : nested) {
      String nc = groupClass(n) + "Decoder";
      w.line("private final " + nc + " " + Names.method(n.name()) + " = new " + nc + "();");
    }
    w.line();
    w.line("@Override");
    w.open("protected int countTag() {");
    w.line("return " + field(g.name()).tag() + ";");
    w.close();
    w.line();
    w.open("void bindTo(FieldReader reader) {");
    w.line("bind(reader, MessageStructure.TOP, 0);");
    w.close();
    if (!nested.isEmpty()) {
      w.line();
      w.line("@Override");
      w.open("protected void onEntry() {");
      for (Member.Group n : nested) {
        w.line("bindNested(" + Names.method(n.name()) + ");");
      }
      w.close();
    }
    for (Member mem : unique(g.members())) {
      w.line();
      if (mem instanceof Member.Group n) {
        groupAccessor(w, n);
      } else {
        getter(w, field(mem.name()));
      }
    }
    w.close();
    put(gc, w);
  }

  private void getter(JavaWriter w, FieldDef f) {
    String name = Names.method(f.name());
    String has = "has" + Names.type(f.name());
    int tag = f.tag();
    w.open("public boolean " + has + "() {");
    w.line("return find(" + tag + ") >= 0;");
    w.close();
    w.line();
    String doc = f.name() + "(" + tag + "), " + f.type();
    switch (f.type().kind()) {
      case INTEGER -> {
        w.javadoc(doc + "; {@code AsciiLongs.INVALID} if absent or not a number.");
        w.open("public long " + name + "() {");
        w.line("return integer(" + tag + ");");
      }
      case DECIMAL -> {
        w.javadoc(doc + "; writes into {@code out}, false if absent or malformed.");
        w.open("public boolean " + name + "(Decimal out) {");
        w.line("return decimal(" + tag + ", out);");
      }
      case CHAR -> {
        w.javadoc(doc + "; 0 if absent.");
        w.open("public byte " + name + "() {");
        w.line("return character(" + tag + ");");
      }
      case BOOLEAN -> {
        w.javadoc(doc + "; false if absent.");
        w.open("public boolean " + name + "() {");
        w.line("return bool(" + tag + ");");
      }
      case TIMESTAMP -> {
        w.javadoc(doc + " as epoch nanos; {@code UtcTimestamps.INVALID} if absent or malformed.");
        w.open("public long " + name + "Nanos() {");
        w.line("return timestamp(" + tag + ");");
      }
      case TEXT, DATA -> {
        w.javadoc(doc + "; shared view, null if absent.");
        w.open("public CharSequence " + name + "() {");
        w.line("return text(" + tag + ");");
      }
    }
    w.close();
  }

  // --- encoders ------------------------------------------------------------------------------

  private void encoderBase() {
    String cls = prefix + "Encoder";
    JavaWriter w =
        file(
            "io.turingfix.core.buffer.Bytes",
            "io.turingfix.core.number.Decimal",
            "io.turingfix.dictionary.codec.AbstractEncoder",
            "javax.annotation.processing.Generated");
    w.javadoc("Base of all " + dictionary.version() + " encoders: standard header setters.");
    w.line(GENERATED);
    w.open("public abstract class " + cls + "<S extends " + cls + "<S>> extends AbstractEncoder<S> {");
    w.line();
    w.line("public static final String BEGIN_STRING = " + Names.javaString(dictionary.version().beginString()) + ";");
    w.line();
    w.line("protected " + cls + "() {}");
    w.line();
    w.line("@Override");
    w.open("protected String beginString() {");
    w.line("return BEGIN_STRING;");
    w.close();
    Set<Integer> managed = Set.of(8, 9, 35, 10); // the writer does these
    for (Member m : transport.expand(transport.header())) {
      if (m instanceof Member.Field f && !managed.contains(field(f.name()).tag())) {
        w.line();
        setter(w, field(f.name()), "S", "self()");
      }
    }
    w.close();
    put(cls, w);
  }

  private void encoder(MessageDef m) {
    String cls = Names.type(m.name()) + "Encoder";
    List<Member> body = expand(ownerOf(m), m.members());
    JavaWriter w =
        file("io.turingfix.core.buffer.Bytes", "io.turingfix.core.number.Decimal", "javax.annotation.processing.Generated");
    w.javadoc("Encoder for " + m.name() + " (MsgType " + m.msgType() + ").");
    w.line(GENERATED);
    w.open("public final class " + cls + " extends " + prefix + "Encoder<" + cls + "> {");
    w.line();
    w.line("public static final String MSG_TYPE = " + Names.javaString(m.msgType()) + ";");
    List<Member.Group> groups = groupsOf(body);
    for (Member.Group g : groups) {
      String gc = groupClass(g) + "Encoder<" + cls + ">";
      w.line("private final " + gc + " " + Names.method(g.name()) + " = new " + groupClass(g) + "Encoder<>();");
    }
    w.line();
    w.line("@Override");
    w.open("public String msgType() {");
    w.line("return MSG_TYPE;");
    w.close();
    Set<String> skip = headerNames();
    for (Member mem : unique(body)) {
      if (skip.contains(mem.name())) {
        continue;
      }
      w.line();
      if (mem instanceof Member.Group g) {
        groupOpener(w, g, cls, "this", "writer", "precision");
      } else {
        setter(w, field(mem.name()), cls, "this");
      }
    }
    w.close();
    put(cls, w);
  }

  private void groupOpener(JavaWriter w, Member.Group g, String selfType, String self, String writer, String precision) {
    String gc = groupClass(g) + "Encoder<" + selfType + ">";
    String name = Names.method(g.name());
    w.javadoc("Writes " + g.name() + "(" + field(g.name()).tag() + ") = count; write each entry delimiter first, then call end().");
    w.open("public " + gc + " " + name + "(int count) {");
    w.line("return " + name + ".open(" + writer + ", " + precision + ", " + self + ", " + field(g.name()).tag() + ", count);");
    w.close();
  }

  private void groupEncoderFile(Member.Group g) {
    String base = groupClass(g) + "Encoder";
    String self = base + "<P>";
    List<Member.Group> nested = groupsOf(g.members());
    JavaWriter w =
        file(
            "io.turingfix.core.buffer.Bytes",
            "io.turingfix.core.number.Decimal",
            "io.turingfix.core.time.TimestampPrecision",
            "io.turingfix.dictionary.codec.AbstractGroupEncoder",
            "io.turingfix.tagvalue.MessageWriter",
            "javax.annotation.processing.Generated");
    w.javadoc("Encoder for the " + g.name() + "(" + field(g.name()).tag() + ") repeating group.");
    w.line(GENERATED);
    w.open("public final class " + base + "<P> extends AbstractGroupEncoder<" + self + ", P> {");
    w.line();
    for (Member.Group n : nested) {
      String nc = groupClass(n) + "Encoder<" + self + ">";
      w.line("private final " + nc + " " + Names.method(n.name()) + " = new " + groupClass(n) + "Encoder<>();");
    }
    w.line();
    w.open(self + " open(MessageWriter writer, TimestampPrecision precision, P parent, int countTag, int count) {");
    w.line("return start(writer, precision, parent, countTag, count);");
    w.close();
    for (Member mem : unique(g.members())) {
      w.line();
      if (mem instanceof Member.Group n) {
        groupOpener(w, n, self, "self()", "writer", "precision");
      } else {
        setter(w, field(mem.name()), self, "self()");
      }
    }
    w.close();
    put(base, w);
  }

  private void setter(JavaWriter w, FieldDef f, String returnType, String self) {
    String name = Names.method(f.name());
    int tag = f.tag();
    String doc = f.name() + "(" + tag + "), " + f.type() + ".";
    w.javadoc(doc);
    switch (f.type().kind()) {
      case INTEGER -> {
        w.open("public " + returnType + " " + name + "(long value) {");
        w.line("writer.putLong(" + tag + ", value);");
      }
      case DECIMAL -> {
        w.open("public " + returnType + " " + name + "(Decimal value) {");
        w.line("writer.putDecimal(" + tag + ", value);");
      }
      case CHAR -> {
        w.open("public " + returnType + " " + name + "(char value) {");
        w.line("writer.putChar(" + tag + ", value);");
      }
      case BOOLEAN -> {
        w.open("public " + returnType + " " + name + "(boolean value) {");
        w.line("writer.putBoolean(" + tag + ", value);");
      }
      case TIMESTAMP -> {
        w.open("public " + returnType + " " + name + "(long epochNanos) {");
        w.line("writer.putUtcTimestamp(" + tag + ", epochNanos, precision);");
      }
      case TEXT -> {
        w.open("public " + returnType + " " + name + "(CharSequence value) {");
        w.line("writer.putAscii(" + tag + ", value);");
      }
      case DATA -> {
        w.javadoc("Raw bytes; write the matching length field first.");
        w.open("public " + returnType + " " + name + "(Bytes src, int offset, int length) {");
        w.line("writer.putBytes(" + tag + ", src, offset, length);");
      }
    }
    w.line("return " + self + ";");
    w.close();
  }

  // --- dispatch ------------------------------------------------------------------------------

  private void handler(List<MessageDef> messages) {
    String cls = prefix + "Handler";
    JavaWriter w =
        file(
            "io.turingfix.core.buffer.Bytes",
            "io.turingfix.dictionary.runtime.MessageStructure",
            "io.turingfix.tagvalue.FieldIndex",
            "javax.annotation.processing.Generated");
    w.javadoc("Callbacks for " + prefix + "Dispatcher. Override the messages you care about; decoders are only valid during the call.");
    w.line(GENERATED);
    w.open("public interface " + cls + " {");
    for (MessageDef m : messages) {
      w.line();
      w.line("default void on" + Names.type(m.name()) + "(" + Names.type(m.name()) + "Decoder message) {");
      w.line("  onOther(message.buffer(), message.fields(), message.structure());");
      w.line("}");
    }
    w.line();
    w.javadoc("Messages without a specific override, and MsgTypes the dictionary doesn't know.");
    w.line("default void onOther(Bytes buffer, FieldIndex fields, MessageStructure structure) {}");
    w.close();
    put(cls, w);
  }

  private void dispatcher(List<MessageDef> messages) {
    String cls = prefix + "Dispatcher";
    JavaWriter w =
        file(
            "io.turingfix.core.buffer.Bytes",
            "io.turingfix.dictionary.runtime.MessageLayout",
            "io.turingfix.dictionary.runtime.MessageStructure",
            "io.turingfix.tagvalue.FieldIndex",
            "javax.annotation.processing.Generated");
    w.javadoc("Routes structured messages to a " + prefix + "Handler. Holds one decoder per message type; not thread-safe.");
    w.line(GENERATED);
    w.open("public final class " + cls + " {");
    w.line();
    for (MessageDef m : messages) {
      String dc = Names.type(m.name()) + "Decoder";
      w.line("private final " + dc + " " + Names.method(m.name()) + " = new " + dc + "();");
    }
    w.line();
    w.javadoc("Returns true if the MsgType had a decoder, false if it went to onOther as unknown.");
    w.open("public boolean dispatch(Bytes buffer, FieldIndex fields, MessageStructure structure, " + prefix + "Handler handler) {");
    w.line("MessageLayout layout = structure.layout();");
    w.open("if (layout == null) {");
    w.line("handler.onOther(buffer, fields, structure);");
    w.line("return false;");
    w.close();
    w.open("switch (layout.msgType()) {");
    for (MessageDef m : messages) {
      String v = Names.method(m.name());
      w.open("case " + Names.javaString(m.msgType()) + " -> {");
      w.line(v + ".wrap(buffer, fields, structure);");
      w.line("handler.on" + Names.type(m.name()) + "(" + v + ");");
      w.close();
    }
    w.open("default -> {");
    w.line("handler.onOther(buffer, fields, structure);");
    w.line("return false;");
    w.close();
    w.close();
    w.line("return true;");
    w.close();
    w.close();
    put(cls, w);
  }

  // --- command line --------------------------------------------------------------------------

  public static void main(String[] args) throws IOException {
    String dict = null;
    String transportArg = null;
    String pkg = null;
    String prefix = null;
    String out = null;
    boolean orchestra = false;
    List<String> overlays = new ArrayList<>();
    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "--dictionary" -> dict = args[++i];
        case "--transport" -> transportArg = args[++i];
        case "--overlay" -> overlays.add(args[++i]);
        case "--orchestra" -> orchestra = true;
        case "--package" -> pkg = args[++i];
        case "--prefix" -> prefix = args[++i];
        case "--out" -> out = args[++i];
        default -> throw new IllegalArgumentException("unknown option " + args[i]);
      }
    }
    if (dict == null || pkg == null || out == null) {
      System.err.println("usage: CodeGenerator --dictionary FIX44|file.xml --package p --out dir [--transport FIXT11|file.xml] [--overlay file.xml]... [--orchestra] [--prefix P]");
      System.exit(2);
    }
    DataDictionary d = orchestra ? OrchestraLoader.load(Path.of(dict)) : load(dict);
    for (String o : overlays) {
      d = io.turingfix.dictionary.DialectMerger.mergeAndCheck(d, QuickFixXmlLoader.load(Path.of(o)));
    }
    DataDictionary t = transportArg == null ? null : load(transportArg);
    int n = new CodeGenerator(d, t, pkg, prefix).writeTo(Path.of(out));
    System.out.println("generated " + n + " files for " + d.version() + " in " + out);
  }

  private static DataDictionary load(String nameOrPath) throws IOException {
    for (Version v : BundledDictionaries.VERSIONS) {
      if (v.id().equalsIgnoreCase(nameOrPath)) {
        return BundledDictionaries.load(v);
      }
    }
    return QuickFixXmlLoader.load(Path.of(nameOrPath));
  }
}
