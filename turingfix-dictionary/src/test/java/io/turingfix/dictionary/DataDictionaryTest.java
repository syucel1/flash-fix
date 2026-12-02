package io.turingfix.dictionary;

import static io.turingfix.dictionary.SampleDictionary.opt;
import static io.turingfix.dictionary.SampleDictionary.req;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class DataDictionaryTest {

  private final DataDictionary dict = SampleDictionary.build();

  @Test
  void lookups() {
    assertThat(dict.field(54).name()).isEqualTo("Side");
    assertThat(dict.field("Side").tag()).isEqualTo(54);
    assertThat(dict.field("Side").value("2").description()).isEqualTo("SELL");
    assertThat(dict.message("D").name()).isEqualTo("NewOrderSingle");
    assertThat(dict.messageByName("ExecutionReport").msgType()).isEqualTo("8");
    assertThat(dict.component("Parties").members()).hasSize(1);
    assertThat(dict.field(9999)).isNull();
    assertThat(dict.message("ZZ")).isNull();
  }

  @Test
  void fieldsAreOrderedByTag() {
    List<Integer> tags = dict.fields().stream().map(FieldDef::tag).toList();
    assertThat(tags).isSorted();
  }

  @Test
  void expandInlinesComponentsAndKeepsGroups() {
    List<Member> body = dict.expand(dict.message("D").members());
    assertThat(body).extracting(Member::name)
        .containsExactly("ClOrdID", "NoPartyIDs", "ExecInst", "Symbol", "Side", "TransactTime", "OrderQty", "OrdType", "Price", "Text");
    Member.Group parties = (Member.Group) body.get(1);
    assertThat(parties.required()).isFalse();
    assertThat(parties.members()).extracting(Member::name)
        .containsExactly("PartyID", "PartyIDSource", "PartyRole", "NoPartySubIDs");
  }

  @Test
  void requiredFieldInOptionalComponentBecomesOptional() {
    DataDictionary d =
        SampleDictionary.builder()
            .component(new ComponentDef("Inner", List.of(req("Symbol"))))
            .message(new MessageDef("Test", "U1", MessageDef.Category.APP, List.of(new Member.Component("Inner", false))))
            .build();
    assertThat(d.expand(d.message("U1").members())).containsExactly(opt("Symbol"));
  }

  @Test
  void equalityIsByContent() {
    assertThat(SampleDictionary.build()).isEqualTo(dict).hasSameHashCodeAs(dict);
    DataDictionary changed = dict.toBuilder().field(new FieldDef(5001, "MyField", FieldType.STRING)).build();
    assertThat(changed).isNotEqualTo(dict);
  }

  @Test
  void duplicateFieldNamesAreRejected() {
    DataDictionary.Builder b = SampleDictionary.builder().field(new FieldDef(5001, "Symbol", FieldType.STRING));
    assertThatThrownBy(b::build).hasMessageContaining("Symbol");
  }

  @Test
  void userDefinedRanges() {
    assertThat(FieldDef.isUserDefinedTag(4999)).isFalse();
    assertThat(FieldDef.isUserDefinedTag(5000)).isTrue();
    assertThat(FieldDef.isUserDefinedTag(10_000)).isFalse();
    assertThat(FieldDef.isUserDefinedTag(20_000)).isTrue();
  }
}
