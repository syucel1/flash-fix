package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import com.code_intelligence.jazzer.junit.FuzzTest;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import io.turingfix.testkit.Requirement;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

class SwarTokenizerTest extends TokenizerContractTest {

  private static final DataFieldTags TAGS = DataFieldTags.defaults();

  @Override
  Tokenizer newTokenizer(DataFieldTags dataTags) {
    return new SwarTokenizer(dataTags);
  }

  @Property(tries = 5_000)
  @Requirement("NFR-REL-02")
  void agreesWithTheSimpleTokenizer(@ForAll("fixish") String text) {
    assertSameResult(text.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
  }

  @FuzzTest(maxDuration = "30s")
  void fuzzAgainstSimpleTokenizer(byte[] data) {
    assertSameResult(data);
  }

  @Test
  void tokenizingDoesNotAllocate() {
    String wire =
        FixMessages.build(
            "FIX.4.4",
            "35=8|34=99|49=BROKER|56=CLIENT|52=20261201-10:00:00.123|37=O-1|11=C-1|17=E-1|150=F|39=2"
                + "|55=VOD.L|54=1|38=100|32=100|31=72.15|151=0|14=100|6=72.15|60=20261201-10:00:00.120");
    Bytes b = FixMessages.direct(wire, 1024);
    Tokenizer t = new SwarTokenizer(TAGS);
    FieldIndex index = new FieldIndex(64);
    AllocationGuard.assertNoAllocation(() -> t.tokenize(b, 0, wire.length(), index));
  }

  private static void assertSameResult(byte[] data) {
    Bytes b = Bytes.wrap(data);
    FieldIndex expected = new FieldIndex(32);
    FieldIndex actual = new FieldIndex(32);
    int r1 = new SimpleTokenizer(TAGS).tokenize(b, 0, data.length, expected);
    int r2 = new SwarTokenizer(TAGS).tokenize(b, 0, data.length, actual);
    assertThat(r2).isEqualTo(r1);
    if (r1 > 0) {
      for (int i = 0; i < r1; i++) {
        assertThat(actual.tag(i)).isEqualTo(expected.tag(i));
        assertThat(actual.valueOffset(i)).isEqualTo(expected.valueOffset(i));
        assertThat(actual.valueLength(i)).isEqualTo(expected.valueLength(i));
      }
    } else {
      assertThat(actual.errorOffset()).isEqualTo(expected.errorOffset());
      assertThat(actual.errorTag()).isEqualTo(expected.errorTag());
    }
  }

  @Provide
  Arbitrary<String> fixish() {
    Arbitrary<String> field =
        Arbitraries.oneOf(
            Arbitraries.integers().between(1, 99_999_999).map(t -> t + "="),
            Arbitraries.of("95=3\u0001", "96=", "8=FIX.4.4\u0001", "=", "0", "\u0001"),
            Arbitraries.strings().withChars("abc=0123456789\u0001").ofMaxLength(6));
    return field.list().ofMaxSize(20).map(parts -> String.join("", parts));
  }
}
