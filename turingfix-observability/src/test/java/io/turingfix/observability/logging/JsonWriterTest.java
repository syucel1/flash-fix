package io.turingfix.observability.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.tagvalue.FixMessages;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonWriterTest {

  private final JsonWriter w = new JsonWriter(4096);

  private String text() {
    return new String(w.buffer().toByteArray(0, w.length()), StandardCharsets.UTF_8);
  }

  @Test
  void nestingAndCommas() {
    w.reset().beginObject()
        .name("a").number(1)
        .name("b").beginArray().string("x").number(-2).bool(true).nullValue().beginObject().endObject().endArray()
        .name("c").beginObject().name("d").bool(false).endObject()
        .endObject();
    assertThat(text()).isEqualTo("{\"a\":1,\"b\":[\"x\",-2,true,null,{}],\"c\":{\"d\":false}}");
    assertThat(JsonCheck.parse(text())).isNotNull();
  }

  @Test
  void escaping() {
    w.reset().beginObject().name("s").string("quote \" backslash \\ newline \n tab \t cr \r").name("u").string("café €").endObject();
    Map<String, Object> doc = JsonCheck.object(text());
    assertThat(doc.get("s")).isEqualTo("quote \" backslash \\ newline \n tab \t cr \r");
    assertThat(doc.get("u")).isEqualTo("café €");
  }

  @Test
  void rawBytesAsLatin1WithSohAsPipe() {
    Bytes b = FixMessages.bytes("8=FIX.4.4\u000158=déjà \"vu\"\u0001");
    w.reset().beginArray().string(b, 0, b.capacity(), true).endArray();
    assertThat(JsonCheck.parse(text())).isEqualTo(List.of("8=FIX.4.4|58=déjà \"vu\"|"));
  }

  @Test
  void numberKeysAndRawNumbers() {
    Bytes px = FixMessages.bytes("101.25");
    w.reset().beginObject().name(55).string("VOD.L").name(44).rawNumber(px, 0, 6).endObject();
    assertThat(text()).isEqualTo("{\"55\":\"VOD.L\",\"44\":101.25}");
  }

  @Test
  void piecewiseStrings() {
    w.reset().beginObject().name("m").beginString().append("seq ").appendNumber(42).append(" ok").endString().endObject();
    assertThat(JsonCheck.object(text()).get("m")).isEqualTo("seq 42 ok");
  }

  @Test
  void isoTimestampsWithNanos() {
    w.reset().beginArray().timestamp(1_796_119_200_123_456_789L).timestamp(0).endArray();
    assertThat(text()).isEqualTo("[\"2026-12-01T10:00:00.123456789Z\",\"1970-01-01T00:00:00.000000000Z\"]");
  }

  @Test
  void limitsAreEnforced() {
    JsonWriter tiny = new JsonWriter(8);
    assertThatThrownBy(() -> tiny.reset().beginObject().name("long name").endObject()).isInstanceOf(IndexOutOfBoundsException.class);
    assertThatThrownBy(() -> w.reset().endObject()).hasMessageContaining("unbalanced");
  }

  @Test
  void documentsAreReusable() {
    w.reset().beginObject().name("a").number(1).endObject().newline();
    w.reset().beginObject().name("b").number(2).endObject().newline();
    assertThat(text()).isEqualTo("{\"b\":2}\n");
  }
}
