package io.turingfix.dictionary.runtime;

import static io.turingfix.dictionary.runtime.Fix44Messages.HEADER;
import static io.turingfix.dictionary.runtime.Fix44Messages.ORDER;
import static io.turingfix.dictionary.runtime.SessionRejectReason.*;
import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.tagvalue.SwarTokenizer;
import io.turingfix.testkit.AllocationGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ValidatorTest {

  private static final String PARTIES = "453=2|448=P1|447=D|452=1|448=P2|447=D|452=3|";
  private static final String ORDER_TAIL = "21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=2";

  private final Fix44Messages msgs = new Fix44Messages();

  private ValidationResult validate(String body) {
    return msgs.validate(ValidationSettings.DEFAULTS, body);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = ';',
      value = {
        "plain order; " + ORDER,
        "logon; 35=A|49=A|56=B|34=1|52=20261201-10:00:00.000|98=0|108=30",
        "order with parties; " + HEADER + "11=O1|" + PARTIES + ORDER_TAIL,
        "nested sub-parties; " + HEADER + "11=O1|453=1|448=P1|447=D|452=1|802=2|523=S1|803=1|523=S2|803=2|" + ORDER_TAIL,
        "market data snapshot; 35=W|49=A|56=B|34=3|52=20261201-10:00:00.000|55=VOD.L|268=2|269=0|270=10.1|271=100|269=1|270=10.2|271=200",
        "single ExecInst; " + ORDER + "|18=G",
        "order list; 35=E|49=A|56=B|34=3|52=20261201-10:00:00.000|66=L1|394=1|68=1|73=1|11=O1|67=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=1",
        "header group; 35=0|49=A|56=B|34=4|627=1|628=HOP|52=20261201-10:00:00.000",
      })
  void validMessages(String name, String body) {
    ValidationResult r = validate(body);
    assertThat(r.ok()).as(r.describe()).isTrue();
    assertThat(r.reason()).isEqualTo(-1);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = ';',
      value = {
        "unknown tag; " + ORDER + "|9999=x; " + INVALID_TAG_NUMBER + "; 9999",
        "user-defined tag; " + ORDER + "|5001=x; " + INVALID_TAG_NUMBER + "; 5001",
        "tag from another message; " + ORDER + "|108=30; " + TAG_NOT_DEFINED_FOR_THIS_MESSAGE_TYPE + "; 108",
        "empty value; " + HEADER + "11=O1|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=|40=2; " + TAG_SPECIFIED_WITHOUT_A_VALUE + "; 38",
        "side out of range; " + HEADER + "11=O1|21=1|55=VOD.L|54=Q|60=20261201-10:00:00.000|38=100|40=2; " + VALUE_IS_INCORRECT + "; 54",
        "bad decimal; " + ORDER + "|99=1.2.3; " + INCORRECT_DATA_FORMAT_FOR_VALUE + "; 99",
        "bad timestamp; " + HEADER + "11=O1|21=1|55=VOD.L|54=1|60=2026-12-01|38=100|40=2; " + INCORRECT_DATA_FORMAT_FOR_VALUE + "; 60",
        "bad boolean; " + ORDER + "|114=X; " + INCORRECT_DATA_FORMAT_FOR_VALUE + "; 114",
        "repeated field; " + ORDER + "|55=BP.L; " + TAG_APPEARS_MORE_THAN_ONCE + "; 55",
        "header field in body; " + ORDER + "|56=C; " + TAG_SPECIFIED_OUT_OF_REQUIRED_ORDER + "; 56",
        "unknown MsgType; 35=ZZ|49=A|56=B|34=2|52=20261201-10:00:00.000; " + INVALID_MSGTYPE + "; 35",
        "missing SendingTime; 35=0|49=A|56=B|34=1; " + REQUIRED_TAG_MISSING + "; 52",
        "missing OrdType; " + HEADER + "11=O1|21=1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100; " + REQUIRED_TAG_MISSING + "; 40",
        "group count too high; " + HEADER + "11=O1|453=3|448=P1|447=D|452=1|448=P2|447=D|452=3|" + ORDER_TAIL + "; " + INCORRECT_NUMINGROUP_COUNT_FOR_REPEATING_GROUP + "; 453",
        "group count too low; " + HEADER + "11=O1|453=1|448=P1|447=D|452=1|448=P2|447=D|452=3|" + ORDER_TAIL + "; " + INCORRECT_NUMINGROUP_COUNT_FOR_REPEATING_GROUP + "; 453",
        "group fields out of order; " + HEADER + "11=O1|453=1|448=P1|452=1|447=D|" + ORDER_TAIL + "; " + REPEATING_GROUP_FIELDS_OUT_OF_ORDER + "; 447",
        "group without delimiter; " + HEADER + "11=O1|453=1|447=D|448=P1|" + ORDER_TAIL + "; " + REPEATING_GROUP_FIELDS_OUT_OF_ORDER + "; 447",
        "repeat inside one entry; " + HEADER + "11=O1|453=1|448=P1|447=D|447=D|" + ORDER_TAIL + "; " + TAG_APPEARS_MORE_THAN_ONCE + "; 447",
        "bad NumInGroup; " + HEADER + "11=O1|453=x|448=P1|" + ORDER_TAIL + "; " + INCORRECT_DATA_FORMAT_FOR_VALUE + "; 453",
        "missing ListSeqNo in an entry; 35=E|49=A|56=B|34=3|52=20261201-10:00:00.000|66=L1|394=1|68=1|73=1|11=O1|55=VOD.L|54=1|60=20261201-10:00:00.000|38=100|40=1; " + REQUIRED_TAG_MISSING + "; 67",
      })
  void invalidMessages(String name, String body, int reason, int refTag) {
    ValidationResult r = validate(body);
    assertThat(r.ok()).isFalse();
    assertThat(r.reason()).as(r.describe()).isEqualTo(reason);
    assertThat(r.refTag()).isEqualTo(refTag);
  }

  @Test
  void settingsSwitchChecksOff() {
    ValidationSettings allowUnknown = new ValidationSettings(true, true, true, true, true, true, false);
    assertThat(msgs.validate(allowUnknown, ORDER + "|108=30").ok()).isTrue();

    ValidationSettings noUserDefined = new ValidationSettings(true, true, true, false, false, true, false);
    assertThat(msgs.validate(noUserDefined, ORDER + "|5001=x").ok()).isTrue();

    ValidationSettings unorderedGroups = new ValidationSettings(true, true, true, true, false, false, false);
    assertThat(msgs.validate(unorderedGroups, HEADER + "11=O1|453=1|448=P1|452=1|447=D|" + ORDER_TAIL).ok()).isTrue();

    ValidationSettings emptyOk = new ValidationSettings(true, true, false, true, false, true, false);
    assertThat(msgs.validate(emptyOk, ORDER + "|58=").ok()).isTrue();

    // a stray header tag in the body: only out-of-order validation catches it
    ValidationSettings orderOff = new ValidationSettings(true, false, true, true, true, true, false);
    assertThat(msgs.validate(orderOff, ORDER + "|56=C").ok()).isTrue();

    assertThat(msgs.validate(ValidationSettings.OFF, ORDER.replace("54=1", "54=Q")).ok()).isTrue();
  }

  @Test
  void describeReadsLikeARejectText() {
    assertThat(validate(ORDER + "|55=X").describe()).isEqualTo("Tag appears more than once, field=55");
    assertThat(validate(ORDER).describe()).isEqualTo("OK");
    assertThat(SessionRejectReason.text(OTHER)).isEqualTo("Other");
  }

  @Test
  void validatingDoesNotAllocate() {
    String wire = FixMessages.build("FIX.4.4", HEADER + "11=O1|" + PARTIES + ORDER_TAIL + "|44=10.5|18=G");
    Bytes b = FixMessages.direct(wire, 1024);
    FieldIndex fields = new FieldIndex(256);
    MessageStructure structure = new MessageStructure(256, 40_000);
    ValidationResult result = new ValidationResult();
    SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
    Validator validator = new Validator(Fix44Messages.FIX44, ValidationSettings.DEFAULTS);
    AllocationGuard.assertNoAllocation(
        () -> {
          tokenizer.tokenize(b, 0, wire.length(), fields);
          validator.validate(b, fields, structure, result);
        });
    assertThat(result.ok()).isTrue();
  }
}
