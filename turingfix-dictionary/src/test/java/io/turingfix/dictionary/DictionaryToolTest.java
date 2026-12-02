package io.turingfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DictionaryToolTest {

  @Test
  void convertsBetweenEveryFormat(@TempDir Path dir) throws Exception {
    Path tfxd = dir.resolve("fix44.tfxd");
    Path orchestra = dir.resolve("fix44.orchestra.xml");
    DictionaryTool.main(new String[] {"convert", "FIX44", tfxd.toString()});
    DictionaryTool.main(new String[] {"convert", tfxd.toString(), orchestra.toString()});
    assertThat(Files.size(tfxd)).isPositive();
    assertThat(Files.readString(orchestra)).contains("fixr:repository");

    DataDictionary original = BundledDictionaries.load(Version.FIX44);
    assertThat(DictionaryTool.load(tfxd.toString())).isEqualTo(original);
    assertThat(DictionaryTool.load(orchestra.toString())).isEqualTo(original);
  }

  @Test
  void mergesAnOverlay(@TempDir Path dir) throws Exception {
    Path overlay = dir.resolve("venue.xml");
    try (var in = getClass().getResourceAsStream("dialect-overlay.xml")) {
      Files.copy(in, overlay);
    }
    Path out = dir.resolve("venue.tfxd");
    DictionaryTool.main(new String[] {"merge", "FIX44", overlay.toString(), out.toString()});
    DataDictionary merged = DictionaryTool.load(out.toString());
    assertThat(merged.message("U1").name()).isEqualTo("VenueStatus");
    assertThat(merged.field(6001).name()).isEqualTo("VenueStrategy");
  }

  @Test
  void bundledNamesAreCaseInsensitive() throws Exception {
    assertThat(DictionaryTool.load("fix50sp2").version()).isEqualTo(Version.FIX50SP2);
  }
}
