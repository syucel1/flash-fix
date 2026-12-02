package io.turingfix.dictionary.runtime;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.DataDictionary;
import io.turingfix.dictionary.DictionaryCheck;
import io.turingfix.dictionary.EnumValue;
import io.turingfix.dictionary.FieldDef;
import io.turingfix.dictionary.FieldType;
import io.turingfix.dictionary.Member;
import io.turingfix.dictionary.MessageDef;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A {@link DataDictionary} flattened into arrays for the hot path: field types and enum values by
 * tag, message layouts by MsgType, scopes with tag indexes. Built once per session type; all
 * lookups are allocation-free.
 *
 * <p>For FIX 5.x, build it from the FIXT 1.1 transport dictionary plus the application dictionary
 * with {@link #compile(DataDictionary, DataDictionary)}: header, trailer and session messages come
 * from the first, application messages from the second.
 */
@HotPath
public final class CompiledDictionary {

  private static final FieldType[] TYPES = FieldType.values();

  private final String description;
  private final byte[] types; // FieldType ordinal + 1 by tag; 0 = not defined
  private final byte[][][] enums; // allowed values by tag; null = any value
  private final Scope header;
  private final Scope trailer;
  private final long[] msgTypeKeys; // sorted
  private final MessageLayout[] layouts; // parallel to msgTypeKeys

  private CompiledDictionary(
      String description,
      byte[] types,
      byte[][][] enums,
      Scope header,
      Scope trailer,
      long[] msgTypeKeys,
      MessageLayout[] layouts) {
    this.description = description;
    this.types = types;
    this.enums = enums;
    this.header = header;
    this.trailer = trailer;
    this.msgTypeKeys = msgTypeKeys;
    this.layouts = layouts;
  }

  public static CompiledDictionary compile(DataDictionary dictionary) {
    return compile(dictionary, null);
  }

  /** Transport (FIXT 1.1) plus application dictionary; {@code application} may be null. */
  public static CompiledDictionary compile(DataDictionary transport, DataDictionary application) {
    DictionaryCheck.requireValid(transport);
    if (application != null) {
      DictionaryCheck.requireValid(application);
    }
    List<DataDictionary> sources = new ArrayList<>();
    sources.add(transport);
    if (application != null) {
      sources.add(application);
    }

    int maxTag = 0;
    for (DataDictionary d : sources) {
      for (FieldDef f : d.fields()) {
        maxTag = Math.max(maxTag, f.tag());
      }
    }
    byte[] types = new byte[maxTag + 1];
    byte[][][] enums = new byte[maxTag + 1][][];
    for (DataDictionary d : sources) { // application definitions win
      for (FieldDef f : d.fields()) {
        types[f.tag()] = (byte) (f.type().ordinal() + 1);
        enums[f.tag()] = f.hasEnum() ? toBytes(f.values()) : null;
      }
    }

    Scope header = scope(transport, transport.expand(transport.header()));
    Scope trailer = scope(transport, transport.expand(transport.trailer()));

    Map<Long, MessageLayout> byKey = new TreeMap<>();
    for (DataDictionary d : sources) {
      for (MessageDef m : d.messages()) {
        long key = key(m.msgType());
        if (key < 0) {
          throw new IllegalArgumentException("MsgType too long: " + m.msgType());
        }
        byKey.put(key, new MessageLayout(m.name(), m.msgType(), m.isAdmin(), scope(d, d.expand(m.members()))));
      }
    }
    long[] keys = new long[byKey.size()];
    MessageLayout[] layouts = new MessageLayout[byKey.size()];
    int i = 0;
    for (Map.Entry<Long, MessageLayout> e : byKey.entrySet()) {
      keys[i] = e.getKey();
      layouts[i++] = e.getValue();
    }
    String desc = transport.version() + (application == null ? "" : "+" + application.version());
    return new CompiledDictionary(desc, types, enums, header, trailer, keys, layouts);
  }

  private static byte[][] toBytes(List<EnumValue> values) {
    byte[][] out = new byte[values.size()][];
    for (int i = 0; i < out.length; i++) {
      out[i] = values.get(i).value().getBytes(StandardCharsets.US_ASCII);
    }
    return out;
  }

  private static Scope scope(DataDictionary d, List<Member> members) {
    int n = members.size();
    int[] tags = new int[n];
    boolean[] required = new boolean[n];
    Scope[] groups = new Scope[n];
    for (int i = 0; i < n; i++) {
      Member m = members.get(i);
      tags[i] = d.requireField(m.name()).tag();
      required[i] = m.required();
      if (m instanceof Member.Group g) {
        groups[i] = scope(d, g.members());
      }
    }
    return new Scope(tags, required, groups);
  }

  // MsgType packed into a long, one byte per character; up to 7 characters, -1 if longer.
  static long key(CharSequence msgType) {
    int n = msgType.length();
    if (n == 0 || n > 7) {
      return -1;
    }
    long k = 0;
    for (int i = 0; i < n; i++) {
      k = (k << 8) | (msgType.charAt(i) & 0xFF);
    }
    return k;
  }

  static long key(Bytes b, int offset, int length) {
    if (length == 0 || length > 7) {
      return -1;
    }
    long k = 0;
    for (int i = 0; i < length; i++) {
      k = (k << 8) | (b.getByte(offset + i) & 0xFF);
    }
    return k;
  }

  /** Layout for a MsgType value in a buffer, or null if the dictionary doesn't have it. */
  public MessageLayout message(Bytes b, int offset, int length) {
    return find(key(b, offset, length));
  }

  public MessageLayout message(CharSequence msgType) {
    return find(key(msgType));
  }

  private MessageLayout find(long key) {
    if (key < 0) {
      return null;
    }
    int i = Arrays.binarySearch(msgTypeKeys, key);
    return i < 0 ? null : layouts[i];
  }

  public int messageCount() {
    return layouts.length;
  }

  public MessageLayout messageAt(int i) {
    return layouts[i];
  }

  public Scope header() {
    return header;
  }

  public Scope trailer() {
    return trailer;
  }

  public boolean isDefined(int tag) {
    return tag > 0 && tag < types.length && types[tag] != 0;
  }

  /** Type of a tag, or null if the dictionary doesn't define it. */
  public FieldType type(int tag) {
    return isDefined(tag) ? TYPES[types[tag] - 1] : null;
  }

  public boolean hasEnum(int tag) {
    return isDefined(tag) && enums[tag] != null;
  }

  /** True if {@code [offset, offset + length)} is one of the tag's enum values (or it has none). */
  public boolean isAllowedValue(int tag, Bytes b, int offset, int length) {
    byte[][] allowed = isDefined(tag) ? enums[tag] : null;
    if (allowed == null) {
      return true;
    }
    for (byte[] v : allowed) {
      if (v.length == length && matches(v, b, offset)) {
        return true;
      }
    }
    return false;
  }

  private static boolean matches(byte[] v, Bytes b, int offset) {
    for (int i = 0; i < v.length; i++) {
      if (v[i] != b.getByte(offset + i)) {
        return false;
      }
    }
    return true;
  }

  @Override
  public String toString() {
    return "CompiledDictionary[" + description + ", " + layouts.length + " messages]";
  }
}
