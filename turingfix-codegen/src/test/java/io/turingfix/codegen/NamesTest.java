package io.turingfix.codegen;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NamesTest {

  @ParameterizedTest
  @CsvSource({
    "ClOrdID, clOrdID, CL_ORD_ID",
    "MDEntryPx, mdEntryPx, MD_ENTRY_PX",
    "NoPartyIDs, noPartyIDs, NO_PARTY_IDS",
    "SecurityIDSource, securityIDSource, SECURITY_ID_SOURCE",
    "Side, side, SIDE",
    "IOIID, ioiid, IOIID",
    "Text, text, TEXT",
    "Price2, price2, PRICE2",
    "LegSecurityAltIDSource, legSecurityAltIDSource, LEG_SECURITY_ALT_ID_SOURCE",
  })
  void methodAndConstantNames(String fix, String method, String constant) {
    assertThat(Names.method(fix)).isEqualTo(method);
    assertThat(Names.constant(fix)).isEqualTo(constant);
  }

  @ParameterizedTest
  @CsvSource({"Count, countField", "Default, defaultField", "Class, classField"})
  void keywordsAndReservedNamesGetASuffix(String fix, String method) {
    assertThat(Names.method(fix)).isEqualTo(method);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      value = {
        "BUY; 1; BUY",
        "PARTIALLY_FILLED; 1; PARTIALLY_FILLED",
        "Buy-Minus; 3; BUY_MINUS",
        "100_SHARES; x; V_100_SHARES",
        "''; 7; VALUE_7",
      })
  void enumConstants(String description, String value, String expected) {
    assertThat(Names.enumConstant(description, value)).isEqualTo(expected);
  }

  @org.junit.jupiter.api.Test
  void misc() {
    assertThat(Names.prefix("FIX44")).isEqualTo("Fix44");
    assertThat(Names.prefix("FIX50SP2")).isEqualTo("Fix50sp2");
    assertThat(Names.type("NewOrderSingle")).isEqualTo("NewOrderSingle");
    assertThat(Names.javaString("a\"b\\c\u0001")).isEqualTo("\"a\\\"b\\\\c\\u0001\"");
  }
}
