package io.turingfix.dictionary;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The {@code .tfxd} runtime dictionary: the IR in a compact binary file that loads without an
 * XML parser: about a tenth of the size of the source XML and roughly twice as fast to load. Engines ship
 * these next to their config; the XML stays the source of truth.
 *
 * <pre>
 * file    := "TFXD" u16 formatVersion u32 crc32(payload) deflate(payload)
 * payload := version fields header trailer components messages
 * </pre>
 *
 * Strings are modified UTF-8 ({@link DataOutputStream#writeUTF}); field types are written by
 * name, so adding a {@link FieldType} constant doesn't break old files.
 */
public final class Tfxd {

  static final int MAGIC = 0x5446_5844; // "TFXD"
  static final int FORMAT_VERSION = 1;

  private static final int FIELD = 1;
  private static final int COMPONENT = 2;
  private static final int GROUP = 3;

  private Tfxd() {}

  public static void write(DataDictionary d, Path file) throws IOException {
    try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file))) {
      write(d, out);
    }
  }

  public static void write(DataDictionary d, OutputStream stream) throws IOException {
    ByteArrayOutputStream raw = new ByteArrayOutputStream(64 * 1024);
    try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(raw), 64 * 1024))) {
      writePayload(d, out);
    }
    byte[] compressed = raw.toByteArray();
    CRC32 crc = new CRC32();
    crc.update(compressed);
    DataOutputStream out = new DataOutputStream(stream);
    out.writeInt(MAGIC);
    out.writeShort(FORMAT_VERSION);
    out.writeInt((int) crc.getValue());
    out.write(compressed);
    out.flush();
  }

  public static DataDictionary read(Path file) throws IOException {
    try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
      return read(in, file.toString());
    }
  }

  public static DataDictionary read(InputStream stream, String source) throws IOException {
    DataInputStream head = new DataInputStream(stream);
    if (head.readInt() != MAGIC) {
      throw new DictionaryFormatException(source, -1, "not a .tfxd file");
    }
    int format = head.readUnsignedShort();
    if (format != FORMAT_VERSION) {
      throw new DictionaryFormatException(source, -1, "unsupported .tfxd format " + format);
    }
    int expectedCrc = head.readInt();
    CheckedInputStream checked = new CheckedInputStream(stream, new CRC32());
    DataDictionary d;
    // readUTF and friends do many tiny reads; without the buffer the inflater dominates
    try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(checked), 64 * 1024))) {
      d = readPayload(in);
      // drain both streams before closing, so the checksum covers every compressed byte
      byte[] skip = new byte[256];
      while (in.read(skip) >= 0) {
        // nothing
      }
      while (checked.read(skip) >= 0) {
        // nothing
      }
    } catch (IOException | IllegalArgumentException e) {
      // a damaged file shows up as a deflate error, a short read, a bad string or a bad value
      throw new DictionaryFormatException(source, -1, "corrupt .tfxd file: " + e.getMessage(), e);
    }
    if ((int) checked.getChecksum().getValue() != expectedCrc) {
      throw new DictionaryFormatException(source, -1, "checksum mismatch, file is damaged");
    }
    return d;
  }

  // --- payload -------------------------------------------------------------------------------

  private static void writePayload(DataDictionary d, DataOutputStream out) throws IOException {
    Version v = d.version();
    out.writeUTF(v.type());
    out.writeByte(v.major());
    out.writeByte(v.minor());
    out.writeByte(v.servicePack());

    out.writeInt(d.fields().size());
    for (FieldDef f : d.fields()) {
      out.writeInt(f.tag());
      out.writeUTF(f.name());
      out.writeUTF(f.type().name());
      out.writeShort(f.values().size());
      for (EnumValue e : f.values()) {
        out.writeUTF(e.value());
        out.writeUTF(e.description());
      }
    }
    writeMembers(d.header(), out);
    writeMembers(d.trailer(), out);
    out.writeInt(d.components().size());
    for (ComponentDef c : d.components()) {
      out.writeUTF(c.name());
      writeMembers(c.members(), out);
    }
    out.writeInt(d.messages().size());
    for (MessageDef m : d.messages()) {
      out.writeUTF(m.name());
      out.writeUTF(m.msgType());
      out.writeBoolean(m.isAdmin());
      writeMembers(m.members(), out);
    }
  }

  private static void writeMembers(List<Member> members, DataOutputStream out) throws IOException {
    out.writeShort(members.size());
    for (Member m : members) {
      switch (m) {
        case Member.Field f -> out.writeByte(FIELD);
        case Member.Component c -> out.writeByte(COMPONENT);
        case Member.Group g -> out.writeByte(GROUP);
      }
      out.writeUTF(m.name());
      out.writeBoolean(m.required());
      if (m instanceof Member.Group g) {
        writeMembers(g.members(), out);
      }
    }
  }

  private static DataDictionary readPayload(DataInputStream in) throws IOException {
    String type = in.readUTF();
    Version version = new Version(type, in.readUnsignedByte(), in.readUnsignedByte(), in.readUnsignedByte());
    DataDictionary.Builder b = DataDictionary.builder(version);

    int fields = in.readInt();
    for (int i = 0; i < fields; i++) {
      int tag = in.readInt();
      String name = in.readUTF();
      String typeName = in.readUTF();
      FieldType ft = FieldType.parse(typeName);
      if (ft == null) {
        throw new IOException("unknown field type " + typeName);
      }
      int n = in.readUnsignedShort();
      List<EnumValue> values = new ArrayList<>(n);
      for (int k = 0; k < n; k++) {
        values.add(new EnumValue(in.readUTF(), in.readUTF()));
      }
      b.field(new FieldDef(tag, name, ft, values));
    }
    b.header(readMembers(in, 0));
    b.trailer(readMembers(in, 0));
    int components = in.readInt();
    for (int i = 0; i < components; i++) {
      String name = in.readUTF();
      b.component(new ComponentDef(name, readMembers(in, 0)));
    }
    int messages = in.readInt();
    for (int i = 0; i < messages; i++) {
      String name = in.readUTF();
      String msgType = in.readUTF();
      MessageDef.Category cat = in.readBoolean() ? MessageDef.Category.ADMIN : MessageDef.Category.APP;
      b.message(new MessageDef(name, msgType, cat, readMembers(in, 0)));
    }
    return b.build();
  }

  private static List<Member> readMembers(DataInputStream in, int depth) throws IOException {
    if (depth > 32) {
      throw new IOException("groups nested too deep");
    }
    int n = in.readUnsignedShort();
    List<Member> out = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      int kind = in.readUnsignedByte();
      String name = in.readUTF();
      boolean required = in.readBoolean();
      out.add(
          switch (kind) {
            case FIELD -> new Member.Field(name, required);
            case COMPONENT -> new Member.Component(name, required);
            case GROUP -> new Member.Group(name, required, readMembers(in, depth + 1));
            default -> throw new IOException("bad member kind " + kind);
          });
    }
    return out;
  }
}
