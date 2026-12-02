package io.turingfix.observability.logging;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.DataDictionary;
import io.turingfix.dictionary.FieldDef;
import io.turingfix.dictionary.FieldType;
import io.turingfix.dictionary.MessageDef;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.SimpleTokenizer;
import io.turingfix.tagvalue.Tokenizer;
import java.util.Map;

/**
 * Turns one FIX message into one Elastic Common Schema (ECS 8.x) JSON line, ready for Filebeat:
 *
 * <pre>{@code
 * {"@timestamp":"2026-12-01T10:00:00.123456789Z",
 *  "ecs":{"version":"8.11.0"},
 *  "event":{"kind":"event","category":["network"],"type":["protocol"],
 *           "dataset":"turingfix.messages","action":"fix-message-in"},
 *  "service":{"name":"turingfix","node":{"name":"engine-1"}},
 *  "fix":{"direction":"in","session":"FIX.4.4:CLIENT->BROKER","begin_string":"FIX.4.4",
 *         "msg_type":"D","msg_type_name":"NewOrderSingle","msg_seq_num":12,
 *         "sender_comp_id":"CLIENT","target_comp_id":"BROKER","sending_time":"20261201-10:00:00.000",
 *         "poss_dup":false,"length":157,"raw":"8=FIX.4.4|9=...|10=123|",
 *         "fields":{"ClOrdID":"O1","Symbol":"VOD.L","Side":"1","Price":10.5}},
 *  "message":"IN D NewOrderSingle 12 CLIENT->BROKER"}
 * }</pre>
 *
 * The {@code fix.*} names match the shipped Elasticsearch index template. {@code fix.fields} is
 * mapped as {@code flattened}, so any number of distinct tags costs one mapping entry. Field keys
 * are dictionary names when a dictionary is given, tag numbers otherwise.
 */
@HotPath
public final class EcsMessageEncoder {

  public static final String ECS_VERSION = "8.11.0";
  public static final String DATASET = "turingfix.messages";

  private final JsonWriter json;
  private final String serviceName;
  private final String nodeName;
  private final boolean includeFields;
  private final boolean includeRaw;
  private final Tokenizer tokenizer;
  private final FieldIndex fields;
  private final String[] tagNames; // by tag, null where unknown
  private final boolean[] numeric; // by tag: write the value as a JSON number
  private final long[] msgTypeKeys; // MsgType packed into a long, sorted
  private final String[] msgTypeNames; // parallel

  /**
   * @param dictionary for field and message names; null to key fields by tag number
   * @param includeFields add every field under {@code fix.fields}
   * @param includeRaw add the whole message (SOH as '|') under {@code fix.raw}
   */
  public EcsMessageEncoder(
      int maxDocument, String serviceName, String nodeName, DataDictionary dictionary, boolean includeFields, boolean includeRaw) {
    this.json = new JsonWriter(maxDocument);
    this.serviceName = serviceName;
    this.nodeName = nodeName;
    this.includeFields = includeFields;
    this.includeRaw = includeRaw;
    this.tokenizer = new SimpleTokenizer(DataFieldTags.defaults());
    this.fields = new FieldIndex(512);
    int maxTag = 0;
    if (dictionary != null) {
      for (FieldDef f : dictionary.fields()) {
        maxTag = Math.max(maxTag, f.tag());
      }
    }
    this.tagNames = new String[maxTag + 1];
    this.numeric = new boolean[maxTag + 1];
    if (dictionary != null) {
      for (FieldDef f : dictionary.fields()) {
        tagNames[f.tag()] = f.name();
        FieldType.Kind k = f.type().kind();
        numeric[f.tag()] = (k == FieldType.Kind.INTEGER || k == FieldType.Kind.DECIMAL) && !f.hasEnum();
      }
    }
    Map<Long, String> names = new java.util.TreeMap<>();
    if (dictionary != null) {
      for (MessageDef m : dictionary.messages()) {
        if (m.msgType().length() <= 7) {
          names.put(pack(m.msgType()), m.name());
        }
      }
    }
    msgTypeKeys = names.keySet().stream().mapToLong(Long::longValue).toArray();
    msgTypeNames = names.values().toArray(new String[0]);
  }

  private static long pack(String msgType) {
    long k = 0;
    for (int i = 0; i < msgType.length(); i++) {
      k = (k << 8) | (msgType.charAt(i) & 0xFF);
    }
    return k;
  }

  /**
   * Encodes one message. Returns the length of the JSON line (with its newline) in {@link
   * #buffer()}, or a negative tokenizer status if the message doesn't parse - in which case the
   * line is still written, with the raw text and {@code event.outcome:"failure"}.
   */
  public int encode(long epochNanos, boolean inbound, CharSequence session, Bytes buf, int offset, int length) {
    int status = tokenizer.tokenize(buf, offset, length, fields);
    JsonWriter w = json.reset();
    w.beginObject();
    w.name("@timestamp").timestamp(epochNanos);
    w.name("ecs").beginObject().name("version").string(ECS_VERSION).endObject();
    w.name("event").beginObject()
        .name("kind").string("event")
        .name("category").beginArray().string("network").endArray()
        .name("type").beginArray().string("protocol").endArray()
        .name("dataset").string(DATASET)
        .name("action").string(inbound ? "fix-message-in" : "fix-message-out")
        .name("outcome").string(status >= 0 ? "success" : "failure")
        .endObject();
    w.name("service").beginObject().name("name").string(serviceName)
        .name("node").beginObject().name("name").string(nodeName).endObject()
        .endObject();

    w.name("fix").beginObject();
    w.name("direction").string(inbound ? "in" : "out");
    w.name("session").string(session);
    w.name("length").number(length);
    int msgType = -1;
    int seq = -1;
    int sender = -1;
    int target = -1;
    if (status >= 0) {
      writeField(w, "begin_string", 8, buf);
      msgType = fields.indexOf(35);
      seq = fields.indexOf(34);
      sender = fields.indexOf(49);
      target = fields.indexOf(56);
      writeField(w, "msg_type", 35, buf);
      String typeName = msgTypeName(buf, msgType);
      if (typeName != null) {
        w.name("msg_type_name").string(typeName);
      }
      if (seq >= 0) {
        w.name("msg_seq_num").rawNumber(buf, fields.valueOffset(seq), fields.valueLength(seq));
      }
      writeField(w, "sender_comp_id", 49, buf);
      writeField(w, "target_comp_id", 56, buf);
      writeField(w, "sending_time", 52, buf);
      int pd = fields.indexOf(43);
      w.name("poss_dup").bool(pd >= 0 && fields.valueLength(pd) == 1 && buf.getByte(fields.valueOffset(pd)) == 'Y');
    }
    if (includeRaw || status < 0) {
      w.name("raw").string(buf, offset, length, true);
    }
    if (includeFields && status >= 0) {
      // Repeating groups repeat tags, and Elasticsearch refuses duplicate keys, so a tag that
      // occurs more than once becomes an array of its values in message order.
      w.name("fields").beginObject();
      int n = fields.count();
      for (int i = 0; i < n; i++) {
        int tag = fields.tag(i);
        if (tag == 8 || tag == 9 || tag == 10 || occursBefore(tag, i)) {
          continue;
        }
        String name = tag < tagNames.length ? tagNames[tag] : null;
        if (name != null) {
          w.name(name);
        } else {
          w.name(tag);
        }
        if (occursAfter(tag, i)) {
          w.beginArray();
          for (int j = i; j < n; j++) {
            if (fields.tag(j) == tag) {
              value(w, buf, tag, j);
            }
          }
          w.endArray();
        } else {
          value(w, buf, tag, i);
        }
      }
      w.endObject();
    }
    w.endObject();

    // human-readable summary for Discover's message column
    w.name("message");
    summary(w, inbound, buf, msgType, seq, sender, target);
    w.endObject().newline();
    return status >= 0 ? w.length() : status;
  }

  /** The encoded line from the last {@link #encode}. */
  public Bytes buffer() {
    return json.buffer();
  }

  public int length() {
    return json.length();
  }

  private void value(JsonWriter w, Bytes buf, int tag, int i) {
    if (tag < numeric.length && numeric[tag] && isPlainNumber(buf, fields.valueOffset(i), fields.valueLength(i))) {
      w.rawNumber(buf, fields.valueOffset(i), fields.valueLength(i));
    } else {
      w.string(buf, fields.valueOffset(i), fields.valueLength(i), false);
    }
  }

  private boolean occursBefore(int tag, int i) {
    for (int j = 0; j < i; j++) {
      if (fields.tag(j) == tag) {
        return true;
      }
    }
    return false;
  }

  private boolean occursAfter(int tag, int i) {
    for (int j = i + 1; j < fields.count(); j++) {
      if (fields.tag(j) == tag) {
        return true;
      }
    }
    return false;
  }

  private void writeField(JsonWriter w, String key, int tag, Bytes buf) {
    int i = fields.indexOf(tag);
    if (i >= 0) {
      w.name(key).string(buf, fields.valueOffset(i), fields.valueLength(i), false);
    }
  }

  private String msgTypeName(Bytes buf, int i) {
    int n = i < 0 ? 0 : fields.valueLength(i);
    if (n == 0 || n > 7 || msgTypeKeys.length == 0) {
      return null;
    }
    long key = 0;
    for (int k = 0; k < n; k++) {
      key = (key << 8) | (buf.getByte(fields.valueOffset(i) + k) & 0xFF);
    }
    int at = java.util.Arrays.binarySearch(msgTypeKeys, key);
    return at < 0 ? null : msgTypeNames[at];
  }

  // "IN D NewOrderSingle 12 CLIENT->BROKER", streamed into the output without a builder
  private void summary(JsonWriter w, boolean inbound, Bytes buf, int msgType, int seq, int sender, int target) {
    w.beginString().append(inbound ? "IN" : "OUT");
    if (msgType >= 0) {
      w.append(" ").append(buf, fields.valueOffset(msgType), fields.valueLength(msgType));
      String name = msgTypeName(buf, msgType);
      if (name != null) {
        w.append(" ").append(name);
      }
    }
    if (seq >= 0) {
      w.append(" ").append(buf, fields.valueOffset(seq), fields.valueLength(seq));
    }
    if (sender >= 0 && target >= 0) {
      w.append(" ").append(buf, fields.valueOffset(sender), fields.valueLength(sender)).append("->")
          .append(buf, fields.valueOffset(target), fields.valueLength(target));
    }
    w.endString();
  }

  private static boolean isPlainNumber(Bytes b, int offset, int length) {
    if (length == 0 || length > 20) {
      return false;
    }
    int i = offset;
    if (b.getByte(i) == '-') {
      i++;
    }
    boolean digit = false;
    boolean dot = false;
    for (; i < offset + length; i++) {
      byte c = b.getByte(i);
      if (c >= '0' && c <= '9') {
        digit = true;
      } else if (c == '.' && !dot) {
        dot = true;
      } else {
        return false;
      }
    }
    // JSON doesn't allow "5." or ".5" or leading zeros like "007"
    byte first = b.getByte(b.getByte(offset) == '-' ? offset + 1 : offset);
    byte last = b.getByte(offset + length - 1);
    return digit && first != '.' && last != '.' && !(first == '0' && length > 1 && b.getByte(offset + 1) != '.');
  }
}
