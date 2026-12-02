package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class TfxdTest {

  static List<Version> versions() {
    return BundledDictionaries.VERSIONS;
  }

  private static byte[] bytes(DataDictionary d) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Tfxd.write(d, out);
    return out.toByteArray();
  }

  @ParameterizedTest
  @MethodSource("versions")
  void roundTripsEveryBundledDictionary(Version v) throws IOException {
    DataDictionary d = BundledDictionaries.load(v);
    byte[] tfxd = bytes(d);
    assertThat(Tfxd.read(new ByteArrayInputStream(tfxd), "mem")).isEqualTo(d);
  }

  @Test
  void muchSmallerThanTheXml() throws IOException {
    byte[] tfxd = bytes(BundledDictionaries.load(Version.FIX44));
    assertThat(tfxd.length).isLessThan(315_399 / 5);
  }

  @Test
  void sampleWithEveryMemberKind(@TempDir Path dir) throws IOException {
    DataDictionary d = SampleDictionary.build();
    Path file = dir.resolve("sample.tfxd");
    Tfxd.write(d, file);
    assertThat(Tfxd.read(file)).isEqualTo(d);
  }

  @Test
  void damageIsDetected() throws IOException {
    byte[] tfxd = bytes(SampleDictionary.build());
    for (int i : new int[] {12, tfxd.length / 2, tfxd.length - 3}) {
      byte[] bad = tfxd.clone();
      bad[i] ^= 0x40;
      assertThatThrownBy(() -> Tfxd.read(new ByteArrayInputStream(bad), "bad.tfxd"))
          .isInstanceOf(DictionaryFormatException.class);
    }
  }

  @Test
  void rejectsOtherFiles() throws IOException {
    byte[] text = "not a dictionary at all".getBytes(StandardCharsets.US_ASCII);
    assertThatThrownBy(() -> Tfxd.read(new ByteArrayInputStream(text), "x.tfxd")).hasMessageContaining("not a .tfxd file");

    byte[] future = bytes(SampleDictionary.build());
    future[5] = 9; // format version
    assertThatThrownBy(() -> Tfxd.read(new ByteArrayInputStream(future), "x.tfxd")).hasMessageContaining("unsupported .tfxd format 9");
  }
}
