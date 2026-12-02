package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class BundledDictionariesTest {

  static List<Version> versions() {
    return BundledDictionaries.VERSIONS;
  }

  @ParameterizedTest
  @MethodSource("versions")
  void everyBundledDictionaryLoadsWithoutErrors(Version v) {
    DataDictionary d = BundledDictionaries.load(v);
    assertThat(d.version()).isEqualTo(v);
    DictionaryCheck.requireValid(d);
    // every message expands, i.e. no dangling component references
    for (MessageDef m : d.messages()) {
      assertThat(d.expand(m.members())).as(m.name()).isNotNull();
    }
  }

  @Test
  void loadsAreCached() {
    assertThat(BundledDictionaries.load(Version.FIX44)).isSameAs(BundledDictionaries.load(Version.FIX44));
  }

  @Test
  void fix44Facts() {
    DataDictionary d = BundledDictionaries.load(Version.FIX44);
    assertThat(d.fields()).hasSize(912);
    assertThat(d.messages()).hasSize(93);
    assertThat(d.message("D").name()).isEqualTo("NewOrderSingle");
    assertThat(d.message("A").isAdmin()).isTrue();
    assertThat(d.field(54).values()).extracting(EnumValue::value).startsWith("1", "2", "3");
    assertThat(d.field("NoPartyIDs").type()).isEqualTo(FieldType.NUMINGROUP);
    assertThat(d.header().get(0).name()).isEqualTo("BeginString");
    assertThat(d.trailer().get(d.trailer().size() - 1).name()).isEqualTo("CheckSum");
  }

  @Test
  void fix5ApplicationDictionariesHaveNoSessionHeader() {
    DataDictionary sp2 = BundledDictionaries.load(Version.FIX50SP2);
    assertThat(sp2.header()).isEmpty();
    assertThat(sp2.version().beginString()).isEqualTo("FIXT.1.1");
    DataDictionary fixt = BundledDictionaries.load(Version.FIXT11);
    assertThat(fixt.message("A").name()).isEqualTo("Logon");
    assertThat(fixt.header()).extracting(Member::name).contains("ApplVerID", "CstmApplVerID");
  }
}
