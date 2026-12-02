package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.Requirement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Requirement({"FR-COD-02", "FR-COD-04"})
/** Behaviour every tokenizer must have. Subclasses plug in the implementation. */
abstract class TokenizerContractTest {

  abstract Tokenizer newTokenizer(DataFieldTags dataTags);

  private final Tokenizer tokenizer = newTokenizer(DataFieldTags.defaults());
  private final FieldIndex index = new FieldIndex(64);

  private int tokenize(String readable) {
    String wire = readable.replace('|', '\u0001');
    Bytes b = FixMessages.bytes(wire);
    return tokenizer.tokenize(b, 0, wire.length(), index);
  }

  private String value(String readable, int field) {
    return readable.replace('|', '\u0001').substring(
        index.valueOffset(field), index.valueOffset(field) + index.valueLength(field));
  }

  @Test
  void splitsFields() {
    String msg = "8=FIX.4.4|9=5|35=0|10=123|";
    assertThat(tokenize(msg)).isEqualTo(4);
    assertThat(index.tag(0)).isEqualTo(8);
    assertThat(value(msg, 0)).isEqualTo("FIX.4.4");
    assertThat(index.tag(2)).isEqualTo(35);
    assertThat(value(msg, 2)).isEqualTo("0");
    assertThat(index.indexOf(10)).isEqualTo(3);
    assertThat(index.indexOf(11)).isEqualTo(-1);
  }

  @Test
  void emptyValuesAreKeptForTheValidatorToReject() {
    String msg = "35=D|58=|11=X|";
    assertThat(tokenize(msg)).isEqualTo(3);
    assertThat(index.valueLength(1)).isZero();
  }

  @Test
  void dataFieldsMayContainDelimiters() {
    String msg = "35=A|95=7|96=ab|c=d|98=0|";
    assertThat(tokenize(msg)).isEqualTo(4);
    assertThat(index.tag(2)).isEqualTo(96);
    assertThat(value(msg, 2)).isEqualTo("ab\u0001c=d");
    assertThat(index.tag(3)).isEqualTo(98);
  }

  @Test
  void signatureComesBeforeChecksum() {
    String msg = "35=0|93=3|89=x|y|10=000|";
    assertThat(tokenize(msg)).isEqualTo(4);
    assertThat(value(msg, 2)).isEqualTo("x\u0001y");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = ';',
      value = {
        "35=0|x5=1|; INVALID_TAG",
        "35=0|055=1|; INVALID_TAG",
        "35=0|=1|; INVALID_TAG",
        "35=0|0=1|; INVALID_TAG",
        "35=0|1234567890=1|; INVALID_TAG",
        "35=0|55|; MALFORMED_FIELD",
        "35=0|123456789012=1|; INVALID_TAG",
        "35=0|55=VOD; MALFORMED_FIELD",
        "35=0|95=x|96=a|; INVALID_DATA_LENGTH",
        "35=0|95=5|96=abc|; MALFORMED_FIELD",
      })
  void rejectsMalformedInput(String msg, String expected) {
    assertThat(Status.describe(tokenize(msg))).isEqualTo(expected);
  }

  @Test
  void stopsAtCapacity() {
    FieldIndex tiny = new FieldIndex(2);
    Bytes b = FixMessages.bytes("1=a\u00012=b\u00013=c\u0001");
    assertThat(tokenizer.tokenize(b, 0, 12, tiny)).isEqualTo(Status.TOO_MANY_FIELDS);
    assertThat(tiny.errorTag()).isEqualTo(3);
  }

  @Test
  void extraDataPairsFromDialects() {
    Tokenizer custom = newTokenizer(DataFieldTags.withExtra(new int[][] {{5001, 5002}}));
    String wire = "5001=3\u00015002=a\u0001b\u0001";
    assertThat(custom.tokenize(FixMessages.bytes(wire), 0, wire.length(), index)).isEqualTo(2);
    assertThat(index.valueLength(1)).isEqualTo(3);
  }
}
