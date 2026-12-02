package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class OrchestraTest {

  static List<Version> versions() {
    return BundledDictionaries.VERSIONS;
  }

  private static DataDictionary roundTrip(DataDictionary d) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    OrchestraWriter.write(d, out);
    return OrchestraLoader.load(new ByteArrayInputStream(out.toByteArray()), "round-trip");
  }

  @ParameterizedTest
  @MethodSource("versions")
  void everyBundledDictionarySurvivesAnOrchestraRoundTrip(Version v) {
    DataDictionary original = BundledDictionaries.load(v);
    DataDictionary back = roundTrip(original);
    assertThat(DictionaryDiff.compare(original, back)).isEmpty();
    assertThat(back).isEqualTo(original);
  }

  @Test
  void readsAFixLatestStyleRepository() throws Exception {
    DataDictionary d;
    try (InputStream in = getClass().getResourceAsStream("orchestra-sample.xml")) {
      d = OrchestraLoader.load(in, "orchestra-sample.xml");
    }
    assertThat(d.version()).isEqualTo(Version.FIX50SP2);
    assertThat(d.field(54).type()).isEqualTo(FieldType.CHAR);
    assertThat(d.field(54).values()).containsExactly(new EnumValue("1", "Buy"), new EnumValue("2", "Sell"));
    assertThat(d.field(9).type()).isEqualTo(FieldType.LENGTH);
    assertThat(d.field(452).type()).isEqualTo(FieldType.INT);

    assertThat(d.header()).extracting(Member::name)
        .containsExactly("BeginString", "BodyLength", "MsgType", "ApplVerID", "SenderCompID", "TargetCompID");
    assertThat(d.header().get(3).required()).isFalse();
    assertThat(d.trailer()).containsExactly(new Member.Field("CheckSum", true));
    assertThat(d.component("StandardHeader")).isNull();

    MessageDef order = d.message("D");
    assertThat(order.category()).isEqualTo(MessageDef.Category.APP);
    assertThat(order.members())
        .containsExactly(
            new Member.Field("ClOrdID", true),
            new Member.Group("NoPartyIDs", false, List.of(new Member.Field("PartyID", false), new Member.Field("PartyRole", false))),
            new Member.Component("Instrument", true),
            new Member.Field("Side", true),
            new Member.Field("OrderQty", true)); // Text is forbidden, so it's not there
    assertThat(d.message("0").isAdmin()).isTrue();
    assertThat(DictionaryCheck.check(d)).isEmpty();
  }

  @Test
  void writerOutputIsNamespacedOrchestra() {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    OrchestraWriter.write(SampleDictionary.build(), out);
    String xml = out.toString(StandardCharsets.UTF_8);
    assertThat(xml)
        .contains("xmlns:fixr=\"" + OrchestraWriter.NAMESPACE + "\"")
        .contains("version=\"FIX.4.4\"")
        .contains("<fixr:field id=\"54\" name=\"Side\" type=\"SideCodeSet\"/>")
        .contains("<fixr:numInGroup id=\"453\"/>")
        .contains("category=\"Session\"");
  }

  @Test
  void danglingReferencesAreErrors() {
    String xml =
        """
        <fixr:repository xmlns:fixr="http://fixprotocol.io/2020/orchestra/repository" version="FIX.4.4">
          <fixr:fields><fixr:field id="55" name="Symbol" type="String"/></fixr:fields>
          <fixr:messages>
            <fixr:message name="X" msgType="U9"><fixr:structure><fixr:fieldRef id="999"/></fixr:structure></fixr:message>
          </fixr:messages>
        </fixr:repository>
        """;
    assertThatThrownBy(
            () -> OrchestraLoader.load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "bad.xml"))
        .isInstanceOf(DictionaryFormatException.class)
        .hasMessageContaining("unknown field id 999");
  }
}
