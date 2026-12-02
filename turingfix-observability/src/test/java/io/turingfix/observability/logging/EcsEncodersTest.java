package io.turingfix.observability.logging;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.testkit.AllocationGuard;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EcsEncodersTest {

  private static final long T0 = 1_796_119_200_123_456_789L;
  private static final String ORDER =
      "35=D|49=CLIENT|56=BROKER|34=12|52=20261201-10:00:00.000|11=O1|453=2|448=P1|447=D|452=1|448=P2|447=D|452=3"
          + "|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=2|44=10.5|58=say \"hi\"";

  private final EcsMessageEncoder named =
      new EcsMessageEncoder(16 * 1024, "turingfix", "engine-1", BundledDictionaries.load(Version.FIX44), true, true);
  private final EcsEventEncoder events = new EcsEventEncoder(4096, "turingfix", "engine-1");

  private static Map<String, Object> doc(Bytes b, int length) {
    String line = new String(b.toByteArray(0, length), StandardCharsets.UTF_8);
    assertThat(line).endsWith("\n").doesNotContain("\n{");
    return JsonCheck.object(line.trim());
  }

  private Map<String, Object> encode(EcsMessageEncoder enc, boolean inbound, String body) {
    String wire = FixMessages.build("FIX.4.4", body);
    int n = enc.encode(T0, inbound, "FIX.4.4:CLIENT->BROKER", FixMessages.bytes(wire), 0, wire.length());
    assertThat(n).isEqualTo(enc.length());
    return doc(enc.buffer(), enc.length());
  }

  @Test
  void messageDocumentFollowsEcs() {
    Map<String, Object> d = encode(named, true, ORDER);
    assertThat(d.get("@timestamp")).isEqualTo("2026-12-01T10:00:00.123456789Z");
    assertThat(JsonCheck.get(d, "ecs.version")).isEqualTo("8.11.0");
    assertThat(JsonCheck.get(d, "event.dataset")).isEqualTo("turingfix.messages");
    assertThat(JsonCheck.get(d, "event.action")).isEqualTo("fix-message-in");
    assertThat(JsonCheck.get(d, "event.category")).isEqualTo(List.of("network"));
    assertThat(JsonCheck.get(d, "service.node.name")).isEqualTo("engine-1");
    assertThat(JsonCheck.get(d, "fix.msg_type")).isEqualTo("D");
    assertThat(JsonCheck.get(d, "fix.msg_type_name")).isEqualTo("NewOrderSingle");
    assertThat(JsonCheck.get(d, "fix.msg_seq_num")).isEqualTo(12L);
    assertThat(JsonCheck.get(d, "fix.sender_comp_id")).isEqualTo("CLIENT");
    assertThat(JsonCheck.get(d, "fix.poss_dup")).isEqualTo(false);
    assertThat((String) JsonCheck.get(d, "fix.raw")).startsWith("8=FIX.4.4|9=").endsWith("|");
    assertThat(d.get("message")).isEqualTo("IN D NewOrderSingle 12 CLIENT->BROKER");
  }

  @Test
  void fieldsAreNamedTypedAndGroupsBecomeArrays() {
    Map<String, Object> d = encode(named, false, ORDER);
    assertThat(JsonCheck.get(d, "fix.fields.Symbol")).isEqualTo("VOD.L");
    assertThat(JsonCheck.get(d, "fix.fields.Price")).isEqualTo(10.5);
    assertThat(JsonCheck.get(d, "fix.fields.OrderQty")).isEqualTo(100L);
    assertThat(JsonCheck.get(d, "fix.fields.Side")).isEqualTo("1"); // enums stay strings
    assertThat(JsonCheck.get(d, "fix.fields.PartyID")).isEqualTo(List.of("P1", "P2"));
    assertThat(JsonCheck.get(d, "fix.fields.PartyRole")).isEqualTo(List.of(1L, 3L));
    assertThat(JsonCheck.get(d, "fix.fields.Text")).isEqualTo("say \"hi\"");
    assertThat(JsonCheck.get(d, "fix.fields.CheckSum")).isNull();
    assertThat(JsonCheck.get(d, "event.action")).isEqualTo("fix-message-out");
  }

  @Test
  void withoutADictionaryFieldsAreKeyedByTag() {
    EcsMessageEncoder plain = new EcsMessageEncoder(16 * 1024, "turingfix", "engine-1", null, true, false);
    Map<String, Object> d = encode(plain, true, "35=0|49=A|56=B|34=1|52=20261201-10:00:00|9999=custom|44=007");
    assertThat(JsonCheck.get(d, "fix.fields.9999")).isEqualTo("custom");
    assertThat(JsonCheck.get(d, "fix.fields.44")).isEqualTo("007"); // no types without a dictionary
    assertThat(JsonCheck.get(d, "fix.raw")).isNull();
    assertThat(JsonCheck.get(d, "fix.msg_type_name")).isNull();
  }

  @Test
  void unparseableInputIsStillLogged() {
    Bytes junk = FixMessages.bytes("not fix at all");
    assertThat(named.encode(T0, true, "S", junk, 0, 14)).isNegative();
    Map<String, Object> d = doc(named.buffer(), named.length());
    assertThat(JsonCheck.get(d, "event.outcome")).isEqualTo("failure");
    assertThat(JsonCheck.get(d, "fix.raw")).isEqualTo("not fix at all");
  }

  @Test
  void eventDocuments() {
    Map<String, Object> state = doc(events.buffer(), events.sessionState(T0, "S", "logged_on", "Logon accepted"));
    assertThat(JsonCheck.get(state, "log.level")).isEqualTo("info");
    assertThat(state.get("event.action")).isEqualTo("session-state");
    assertThat(JsonCheck.get(state, "fix.state")).isEqualTo("logged_on");

    Map<String, Object> reject = doc(events.buffer(), events.reject(T0, "S", 13, 5, 54, "bad side"));
    assertThat(JsonCheck.get(reject, "log.level")).isEqualTo("warn");
    assertThat(JsonCheck.get(reject, "fix.reject.reason_code")).isEqualTo(5L);
    assertThat(JsonCheck.get(reject, "fix.reject.reason")).isEqualTo("Value is incorrect (out of range) for this tag");
    assertThat(JsonCheck.get(reject, "fix.reject.ref_tag")).isEqualTo(54L);
    assertThat(reject.get("event.outcome")).isEqualTo("failure");

    Map<String, Object> gap = doc(events.buffer(), events.sequenceGap(T0, "S", 10, 15));
    assertThat(gap.get("message")).isEqualTo("sequence gap: expected 10, received 15");

    Map<String, Object> error = doc(events.buffer(), events.error(T0, "S", "io", "Connection reset"));
    assertThat(JsonCheck.get(error, "error.type")).isEqualTo("io");
    assertThat(JsonCheck.get(error, "log.level")).isEqualTo("error");

    Map<String, Object> mark = doc(events.buffer(), events.mark(T0, EcsEventEncoder.Level.DEBUG, null, "market open"));
    assertThat(mark.get("fix")).isNull();
    assertThat(mark.get("message")).isEqualTo("market open");
  }

  @Test
  void encodingDoesNotAllocate() {
    String wire = FixMessages.build("FIX.4.4", ORDER);
    Bytes b = FixMessages.direct(wire, 2048);
    AllocationGuard.assertNoAllocation(() -> named.encode(T0, true, "FIX.4.4:CLIENT->BROKER", b, 0, wire.length()), 50_000, 20_000);
  }
}
