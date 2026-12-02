package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuickFixXmlLoaderTest {

  private static DataDictionary load(String xml) {
    return QuickFixXmlLoader.load(
        new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "test.xml");
  }

  private static final String SMALL =
      """
      <fix type='FIX' major='4' minor='4' servicepack='0'>
       <header>
        <field name='BeginString' required='Y'/>
        <field name='MsgType' required='Y'/>
       </header>
       <messages>
        <message name='Thing' msgtype='U1' msgcat='app'>
         <field name='Symbol' required='Y'/>
         <!-- comments are fine -->
         <component name='Legs' required='N'/>
         <group name='NoNotes' required='N'>
          <field name='Text' required='N'/>
         </group>
        </message>
        <message name='Ping' msgtype='U2' msgcat='admin'/>
       </messages>
       <trailer>
        <field name='CheckSum' required='Y'/>
       </trailer>
       <components>
        <component name='Legs'>
         <group name='NoLegs' required='Y'>
          <field name='LegSymbol' required='Y'/>
         </group>
        </component>
       </components>
       <fields>
        <field number='8' name='BeginString' type='STRING'/>
        <field number='10' name='CheckSum' type='STRING'/>
        <field number='35' name='MsgType' type='STRING'>
         <value enum='U1' description='THING'/>
         <value enum='U2' description='PING'/>
        </field>
        <field number='55' name='Symbol' type='STRING'/>
        <field number='58' name='Text' type='STRING'/>
        <field number='555' name='NoLegs' type='NUMINGROUP'/>
        <field number='600' name='LegSymbol' type='STRING'/>
        <field number='5001' name='NoNotes' type='NUMINGROUP'/>
       </fields>
      </fix>
      """;

  @Test
  void readsEverySection() {
    DataDictionary d = load(SMALL);
    assertThat(d.version()).isEqualTo(Version.FIX44);
    assertThat(d.header()).extracting(Member::name).containsExactly("BeginString", "MsgType");
    assertThat(d.trailer()).containsExactly(new Member.Field("CheckSum", true));
    assertThat(d.fields()).hasSize(8);
    assertThat(d.field(35).values()).extracting(EnumValue::description).containsExactly("THING", "PING");

    MessageDef thing = d.message("U1");
    assertThat(thing.category()).isEqualTo(MessageDef.Category.APP);
    assertThat(thing.members())
        .containsExactly(
            new Member.Field("Symbol", true),
            new Member.Component("Legs", false),
            new Member.Group("NoNotes", false, List.of(new Member.Field("Text", false))));
    assertThat(d.message("U2").isAdmin()).isTrue();
    assertThat(d.message("U2").members()).isEmpty();

    assertThat(d.component("Legs").members().get(0)).isInstanceOf(Member.Group.class);
    assertThat(DictionaryCheck.check(d)).isEmpty();
  }

  @Test
  void partialFilesLoad() {
    DataDictionary overlay =
        load(
            """
            <fix major='4' minor='4'>
             <fields><field number='5001' name='MyTag' type='INT'/></fields>
            </fix>
            """);
    assertThat(overlay.field(5001).type()).isEqualTo(FieldType.INT);
    assertThat(overlay.messages()).isEmpty();
  }

  @Test
  void unknownTypeIsReportedWithItsLine() {
    String xml =
        """
        <fix major='4' minor='4'>
         <fields>
          <field number='1' name='Account' type='STRING'/>
          <field number='2' name='Weird' type='BANANA'/>
         </fields>
        </fix>
        """;
    assertThatThrownBy(() -> load(xml))
        .isInstanceOf(DictionaryFormatException.class)
        .hasMessageContaining("test.xml:4")
        .hasMessageContaining("BANANA");
  }

  @Test
  void otherErrors() {
    assertThatThrownBy(() -> load("<dictionary/>")).hasMessageContaining("expected <fix>");
    assertThatThrownBy(() -> load("<fix><fields><field name='X' type='INT'/></fields></fix>"))
        .hasMessageContaining("no valid number");
    assertThatThrownBy(() -> load("<fix><messages><message msgtype='1'/></messages></fix>"))
        .hasMessageContaining("no name attribute");
    assertThatThrownBy(() -> load("<fix><header><bogus name='x'/></header></fix>"))
        .hasMessageContaining("unexpected <bogus>");
    assertThatThrownBy(() -> load("<fix><header>")).isInstanceOf(DictionaryFormatException.class);
  }

  @Test
  void doctypesAreNotFollowed() {
    String xml =
        "<!DOCTYPE fix [<!ENTITY x SYSTEM 'file:///etc/passwd'>]>"
            + "<fix><fields><field number='1' name='A' type='STRING'><value enum='&x;' description='X'/></field></fields></fix>";
    assertThatThrownBy(() -> load(xml)).isInstanceOf(DictionaryFormatException.class);
  }
}
