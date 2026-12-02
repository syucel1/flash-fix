package io.turingfix.dictionary;

import static io.turingfix.dictionary.SampleDictionary.opt;
import static io.turingfix.dictionary.SampleDictionary.req;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.dictionary.DictionaryCheck.Problem;
import io.turingfix.dictionary.DictionaryCheck.Severity;
import java.util.List;
import org.junit.jupiter.api.Test;

class DictionaryCheckTest {

  private static List<String> errors(DataDictionary d) {
    return DictionaryCheck.check(d).stream()
        .filter(p -> p.severity() == Severity.ERROR)
        .map(Problem::toString)
        .toList();
  }

  @Test
  void sampleIsClean() {
    assertThat(DictionaryCheck.check(SampleDictionary.build())).isEmpty();
  }

  @Test
  void danglingReferences() {
    DataDictionary d =
        SampleDictionary.builder()
            .message(
                new MessageDef(
                    "Broken",
                    "U1",
                    MessageDef.Category.APP,
                    List.of(req("NoSuchField"), new Member.Component("NoSuchComponent", true))))
            .build();
    assertThat(errors(d))
        .anyMatch(s -> s.contains("message U1") && s.contains("unknown field NoSuchField"))
        .anyMatch(s -> s.contains("unknown component NoSuchComponent"));
  }

  @Test
  void componentCycles() {
    DataDictionary d =
        SampleDictionary.builder()
            .component(new ComponentDef("A", List.of(new Member.Component("B", false))))
            .component(new ComponentDef("B", List.of(opt("Text"), new Member.Component("A", false))))
            .message(new MessageDef("Loop", "U2", MessageDef.Category.APP, List.of(new Member.Component("A", false))))
            .build();
    assertThat(errors(d)).anyMatch(s -> s.contains("cycle: A -> B -> A"));
    assertThatThrownBy(() -> DictionaryCheck.requireValid(d)).hasMessageContaining("cycle");
  }

  @Test
  void badEnumValues() {
    DataDictionary d =
        SampleDictionary.builder()
            .field(new FieldDef(5001, "Flag", FieldType.BOOLEAN, List.of(new EnumValue("T", "TRUE"))))
            .field(new FieldDef(5002, "Code", FieldType.INT, List.of(new EnumValue("x", "X"))))
            .field(new FieldDef(5003, "Flags", FieldType.MULTIPLECHARVALUE, List.of(new EnumValue("A B", "AB"))))
            .build();
    assertThat(errors(d)).hasSize(3);
  }

  @Test
  void groupCountFieldThatIsNotNumInGroupIsOnlyAWarning() {
    DataDictionary d =
        SampleDictionary.builder()
            .field(new FieldDef(5010, "NoThings", FieldType.INT))
            .message(
                new MessageDef(
                    "Things", "U3", MessageDef.Category.APP, List.of(new Member.Group("NoThings", false, List.of(opt("Text"))))))
            .build();
    List<Problem> problems = DictionaryCheck.requireValid(d);
    assertThat(problems).singleElement().extracting(Problem::severity).isEqualTo(Severity.WARNING);
  }

  @Test
  void repeatedTagAndMisplacedData() {
    DataDictionary d =
        SampleDictionary.builder()
            .message(
                new MessageDef(
                    "Odd", "U4", MessageDef.Category.APP, List.of(opt("Text"), opt("RawData"), opt("Text"))))
            .build();
    assertThat(DictionaryCheck.check(d))
        .extracting(Problem::message)
        .contains("Text appears more than once at the same level", "data field RawData is not directly after its length field");
  }
}
