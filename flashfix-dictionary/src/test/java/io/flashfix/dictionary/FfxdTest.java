package io.flashfix.dictionary;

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

class FfxdTest {

  static List<Version> versions() {
    return BundledDictionaries.VERSIONS;
  }

  private static byte[] bytes(DataDictionary d) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Ffxd.write(d, out);
    return out.toByteArray();
  }

  @ParameterizedTest
  @MethodSource("versions")
  void roundTripsEveryBundledDictionary(Version v) throws IOException {
    DataDictionary d = BundledDictionaries.load(v);
    byte[] ffxd = bytes(d);
    assertThat(Ffxd.read(new ByteArrayInputStream(ffxd), "mem")).isEqualTo(d);
  }

  @Test
  void muchSmallerThanTheXml() throws IOException {
    byte[] ffxd = bytes(BundledDictionaries.load(Version.FIX44));
    assertThat(ffxd.length).isLessThan(315_399 / 5);
  }

  @Test
  void sampleWithEveryMemberKind(@TempDir Path dir) throws IOException {
    DataDictionary d = SampleDictionary.build();
    Path file = dir.resolve("sample.ffxd");
    Ffxd.write(d, file);
    assertThat(Ffxd.read(file)).isEqualTo(d);
  }

  @Test
  void damageIsDetected() throws IOException {
    byte[] ffxd = bytes(SampleDictionary.build());
    for (int i : new int[] {12, ffxd.length / 2, ffxd.length - 3}) {
      byte[] bad = ffxd.clone();
      bad[i] ^= 0x40;
      assertThatThrownBy(() -> Ffxd.read(new ByteArrayInputStream(bad), "bad.ffxd"))
          .isInstanceOf(DictionaryFormatException.class);
    }
  }

  @Test
  void rejectsOtherFiles() throws IOException {
    byte[] text = "not a dictionary at all".getBytes(StandardCharsets.US_ASCII);
    assertThatThrownBy(() -> Ffxd.read(new ByteArrayInputStream(text), "x.ffxd")).hasMessageContaining("not a .ffxd file");

    byte[] future = bytes(SampleDictionary.build());
    future[5] = 9; // format version
    assertThatThrownBy(() -> Ffxd.read(new ByteArrayInputStream(future), "x.ffxd")).hasMessageContaining("unsupported .ffxd format 9");
  }
}
