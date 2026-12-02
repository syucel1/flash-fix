package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DialectMergerTest {

  private DataDictionary base;
  private DataDictionary merged;

  @BeforeEach
  void merge() throws Exception {
    base = BundledDictionaries.load(Version.FIX44);
    try (InputStream in = getClass().getResourceAsStream("dialect-overlay.xml")) {
      merged = DialectMerger.mergeAndCheck(base, QuickFixXmlLoader.load(in, "dialect-overlay.xml"));
    }
  }

  @Test
  void addsFieldsAndMergesEnums() {
    assertThat(merged.field(6001).name()).isEqualTo("VenueStrategy");
    assertThat(merged.field(54).value("Z").description()).isEqualTo("VENUE_SPECIAL");
    assertThat(merged.field(54).value("1").description()).isEqualTo("BUY_ORDER");
    assertThat(merged.field(54).values()).hasSize(base.field(54).values().size() + 1);
  }

  @Test
  void tightensAndExtendsMessages() {
    List<Member> order = merged.message("D").members();
    assertThat(order).contains(new Member.Field("Account", true));
    assertThat(order.get(order.size() - 1)).isEqualTo(new Member.Field("VenueStrategy", false));
    assertThat(order).hasSize(base.message("D").members().size() + 1);
    assertThat(merged.message("U1").name()).isEqualTo("VenueStatus");
    assertThat(merged.header()).contains(new Member.Field("OnBehalfOfCompID", true));
  }

  @Test
  void diffShowsExactlyTheDialect() {
    assertThat(DictionaryDiff.compare(base, merged))
        .contains(
            "field 6001 (VenueStrategy) only on the right",
            "field 54 enum values differ (16 vs 17)",
            "message U1 (VenueStatus) only on the right",
            "header OnBehalfOfCompID required false != true",
            "message D Account required false != true");
  }

  @Test
  void mergingTheBaseIntoItselfChangesNothing() {
    assertThat(DialectMerger.merge(base, base)).isEqualTo(base);
  }
}
