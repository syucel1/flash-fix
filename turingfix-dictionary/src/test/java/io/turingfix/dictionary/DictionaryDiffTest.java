package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class DictionaryDiffTest {

  private final DataDictionary sample = SampleDictionary.build();

  @Test
  void identicalDictionaries() {
    assertThat(DictionaryDiff.compare(sample, SampleDictionary.build())).isEmpty();
    assertThat(DictionaryDiff.same(sample, sample)).isTrue();
  }

  @Test
  void componentRefactoringIsNotADifference() {
    // inline the Parties component into NewOrderSingle by hand
    MessageDef d = sample.message("D");
    List<Member> inlined = sample.expand(d.members());
    DataDictionary other =
        sample.toBuilder().message(new MessageDef(d.name(), d.msgType(), d.category(), inlined)).build();
    assertThat(DictionaryDiff.compare(sample, other)).isEmpty();
  }

  @Test
  void reportsFieldAndLayoutChanges() {
    DataDictionary other =
        sample.toBuilder()
            .field(new FieldDef(44, "Price", FieldType.FLOAT))
            .field(new FieldDef(5001, "Extra", FieldType.STRING))
            .message(
                new MessageDef(
                    "Heartbeat", "0", MessageDef.Category.ADMIN, List.of(new Member.Field("TestReqID", true))))
            .build();
    assertThat(DictionaryDiff.compare(sample, other))
        .containsExactly(
            "field 44 type PRICE != FLOAT",
            "field 5001 (Extra) only on the right",
            "message 0 TestReqID required false != true");
  }
}
