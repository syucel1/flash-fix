package io.flashfix.dictionary;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Golden files for every bundled dictionary. After an intentional change, regenerate with
 * {@code ./gradlew :flashfix-dictionary:test -Dflashfix.updateSnapshots=true} and review the
 * diff.
 */
class DictionarySnapshotTest {

  private static final Path DIR = Path.of("src/test/resources/io/flashfix/dictionary/snapshots");

  static List<Version> versions() {
    return BundledDictionaries.VERSIONS;
  }

  @ParameterizedTest
  @MethodSource("versions")
  void matchesGoldenFile(Version v) throws IOException {
    String actual = DictionarySnapshot.render(BundledDictionaries.load(v));
    String file = v.id() + ".txt";
    if (Boolean.getBoolean("flashfix.updateSnapshots")) {
      Files.writeString(DIR.resolve(file), actual);
    }
    try (InputStream in = getClass().getResourceAsStream("snapshots/" + file)) {
      assertThat(in).as("golden file " + file).isNotNull();
      String expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      assertThat(actual).isEqualTo(expected);
    }
  }
}
