package io.turingfix.dictionary.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.FieldType;
import io.turingfix.dictionary.SampleDictionary;
import io.turingfix.dictionary.Version;
import io.turingfix.tagvalue.FixMessages;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CompiledDictionaryTest {

  @Test
  void typesEnumsAndMessages() {
    CompiledDictionary d = CompiledDictionary.compile(SampleDictionary.build());
    assertThat(d.type(54)).isEqualTo(FieldType.CHAR);
    assertThat(d.type(9999)).isNull();
    assertThat(d.isDefined(0)).isFalse();
    assertThat(d.hasEnum(54)).isTrue();
    assertThat(d.hasEnum(55)).isFalse();

    Bytes side = FixMessages.bytes("12Q");
    assertThat(d.isAllowedValue(54, side, 0, 1)).isTrue();
    assertThat(d.isAllowedValue(54, side, 1, 1)).isTrue();
    assertThat(d.isAllowedValue(54, side, 2, 1)).isFalse();
    assertThat(d.isAllowedValue(55, side, 2, 1)).isTrue();

    assertThat(d.message("D").name()).isEqualTo("NewOrderSingle");
    assertThat(d.message(FixMessages.bytes("8"), 0, 1).name()).isEqualTo("ExecutionReport");
    assertThat(d.message("ZZ")).isNull();
    assertThat(d.message("TOOLONGTYPE")).isNull();
    assertThat(d.messageCount()).isEqualTo(4);
  }

  @Test
  void scopesFollowDictionaryOrder() {
    CompiledDictionary d = CompiledDictionary.compile(SampleDictionary.build());
    Scope body = d.message("D").body();
    assertThat(body.tagAt(0)).isEqualTo(11);
    assertThat(body.positionOf(453)).isEqualTo(1);
    Scope parties = body.group(453);
    assertThat(parties.delimiter()).isEqualTo(448);
    assertThat(parties.group(802).delimiter()).isEqualTo(523);
    assertThat(body.groupAt(0)).isNull();
    assertThat(body.requiredCount()).isEqualTo(6);
    assertThat(d.header().contains(52)).isTrue();
    assertThat(d.trailer().tagAt(d.trailer().size() - 1)).isEqualTo(10);
  }

  @Test
  void fixtPlusApplicationDictionary() {
    CompiledDictionary d =
        CompiledDictionary.compile(
            BundledDictionaries.load(Version.FIXT11), BundledDictionaries.load(Version.FIX50SP2));
    assertThat(d.message("A").isAdmin()).isTrue(); // from FIXT
    assertThat(d.message("D").isAdmin()).isFalse(); // from FIX 5.0 SP2
    assertThat(d.header().contains(1128)).isTrue(); // ApplVerID
    assertThat(d.toString()).contains("FIXT11+FIX50SP2");
  }

  @Test
  void settingsFromQuickFixJNames() {
    ValidationSettings s =
        ValidationSettings.fromSettings(
            Map.of("ValidateUserDefinedFields", "N", "AllowUnknownMsgFields", "Y", "ValidateFieldsOutOfOrder", "false"));
    assertThat(s.validateUserDefinedFields()).isFalse();
    assertThat(s.allowUnknownMessageFields()).isTrue();
    assertThat(s.validateFieldsOutOfOrder()).isFalse();
    assertThat(s.validateFieldsHaveValues()).isTrue();
    assertThat(ValidationSettings.fromSettings(Map.of())).isEqualTo(ValidationSettings.DEFAULTS);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> ValidationSettings.fromSettings(Map.of("ValidateIncomingMessage", "maybe")))
        .hasMessageContaining("ValidateIncomingMessage");
  }
}
