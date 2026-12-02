package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class VersionTest {

  @Test
  void beginStrings() {
    assertThat(Version.FIX42.beginString()).isEqualTo("FIX.4.2");
    assertThat(Version.FIX44.beginString()).isEqualTo("FIX.4.4");
    assertThat(Version.FIXT11.beginString()).isEqualTo("FIXT.1.1");
    assertThat(Version.FIX50SP2.beginString()).isEqualTo("FIXT.1.1");
  }

  @Test
  void applVerIds() {
    assertThat(Version.FIX40.applVerId()).isEqualTo("2");
    assertThat(Version.FIX44.applVerId()).isEqualTo("6");
    assertThat(Version.FIX50.applVerId()).isEqualTo("7");
    assertThat(Version.FIX50SP2.applVerId()).isEqualTo("9");
    assertThat(Version.FIXT11.applVerId()).isNull();
  }

  @Test
  void ids() {
    assertThat(Version.FIX44.id()).isEqualTo("FIX44");
    assertThat(Version.FIX50SP1.id()).isEqualTo("FIX50SP1");
    assertThat(Version.FIXT11.id()).isEqualTo("FIXT11");
    assertThat(Version.FIX50.usesFixt()).isTrue();
    assertThat(Version.FIX44.usesFixt()).isFalse();
    assertThat(Version.FIXT11.isTransport()).isTrue();
  }

  @Test
  void rejectsUnknownTypes() {
    assertThatThrownBy(() -> new Version("FAST", 1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
  }
}
