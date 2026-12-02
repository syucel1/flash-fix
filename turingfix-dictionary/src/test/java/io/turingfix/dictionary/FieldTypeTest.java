package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class FieldTypeTest {

  @ParameterizedTest
  @CsvSource({
    "STRING, STRING",
    "Int, INT",
    "Qty, QTY",
    "UTCTimestamp, UTCTIMESTAMP",
    "MultipleCharValue, MULTIPLECHARVALUE",
    "NumInGroup, NUMINGROUP",
    "LocalMktDate, LOCALMKTDATE",
    "XMLDATA, XMLDATA"
  })
  void parsesQuickFixAndOrchestraSpellings(String name, FieldType expected) {
    assertThat(FieldType.parse(name)).isEqualTo(expected);
  }

  @ParameterizedTest
  @EnumSource(FieldType.class)
  void everyTypeParsesFromItsOwnName(FieldType type) {
    assertThat(FieldType.parse(type.name())).isEqualTo(type);
  }

  @org.junit.jupiter.api.Test
  void unknownAndAliases() {
    assertThat(FieldType.parse("FANCY")).isNull();
    assertThat(FieldType.TIME.canonical()).isEqualTo(FieldType.UTCTIMESTAMP);
    assertThat(FieldType.UTCDATE.canonical()).isEqualTo(FieldType.UTCDATEONLY);
    assertThat(FieldType.PRICE.canonical()).isEqualTo(FieldType.PRICE);
    assertThat(FieldType.MULTIPLESTRINGVALUE.isMultiValue()).isTrue();
    assertThat(FieldType.XMLDATA.isData()).isTrue();
    assertThat(FieldType.QTY.kind()).isEqualTo(FieldType.Kind.DECIMAL);
  }
}
