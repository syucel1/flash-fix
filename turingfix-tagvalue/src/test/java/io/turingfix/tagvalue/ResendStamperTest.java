package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.testkit.AllocationGuard;
import java.time.Instant;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;
import org.junit.jupiter.api.Test;

class ResendStamperTest {

  private static final long NOW =
      Instant.parse("2026-12-02T09:30:00.000Z").toEpochMilli() * 1_000_000L;

  private final ResendStamper stamper = new ResendStamper(TimestampPrecision.MILLIS);
  private final SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
  private final FieldIndex fields = new FieldIndex(64);
  private final Bytes out = Bytes.allocateDirect(4096);

  private String restamp(String body) {
    String wire = FixMessages.build("FIX.4.4", body);
    Bytes src = FixMessages.bytes(wire);
    assertThat(tokenizer.tokenize(src, 0, wire.length(), fields)).isPositive();
    int n = stamper.restamp(src, 0, wire.length(), fields, NOW, out, 0);
    assertThat(n).isPositive();
    assertThat(new Framer(8192, true).frame(out, 0, n)).isEqualTo(n);
    return FixMessages.readable(out, 0, n);
  }

  @Test
  void addsPossDupAndOrigSendingTime() {
    String result = restamp("35=D|34=7|49=A|56=B|52=20261201-10:00:00.000|11=X|55=VOD.L");
    String expected =
        FixMessages.build(
            "FIX.4.4",
            "35=D|34=7|49=A|56=B|52=20261202-09:30:00.000|43=Y|122=20261201-10:00:00.000"
                + "|11=X|55=VOD.L");
    assertThat(result).isEqualTo(FixMessages.readable(expected));
  }

  @Test
  void replacesAnExistingPossDupFlag() {
    String result = restamp("35=D|34=7|43=N|49=A|56=B|52=20261201-10:00:00.000|11=X");
    assertThat(result).doesNotContain("43=N").containsOnlyOnce("43=Y");
  }

  @Test
  void keepsTheFirstOrigSendingTimeOnASecondResend() {
    String result =
        restamp(
            "35=D|34=7|43=Y|49=A|56=B|52=20261201-11:00:00.000|122=20261201-10:00:00.000|11=X");
    assertThat(result)
        .containsOnlyOnce("122=")
        .contains("122=20261201-10:00:00.000")
        .contains("52=20261202-09:30:00.000");
  }

  @Test
  void dataFieldsAreCopiedUntouched() {
    String result = restamp("35=B|34=9|49=A|56=B|52=20261201-10:00:00.000|148=Hi|95=4|96=a\u0001=b");
    assertThat(result).contains("|95=4|96=a|=b|");
  }

  @Test
  void rejectsMessagesWithoutSendingTime() {
    String wire = FixMessages.build("FIX.4.4", "35=0|34=1|49=A|56=B");
    Bytes src = FixMessages.bytes(wire);
    tokenizer.tokenize(src, 0, wire.length(), fields);
    assertThat(stamper.restamp(src, 0, wire.length(), fields, NOW, out, 0))
        .isEqualTo(Status.MALFORMED_FIELD);
  }

  @Test
  void rejectsWhenTheOutputCannotHoldIt() {
    String wire = FixMessages.build("FIX.4.4", "35=0|34=1|49=A|56=B|52=20261201-10:00:00.000");
    Bytes src = FixMessages.bytes(wire);
    tokenizer.tokenize(src, 0, wire.length(), fields);
    assertThat(stamper.restamp(src, 0, wire.length(), fields, NOW, Bytes.allocate(32), 0))
        .isEqualTo(Status.BUFFER_TOO_SMALL);
  }

  // order-sized free text, roughly what a resent 35=8 looks like
  @Property(tries = 300)
  void resultAlwaysFramesAndKeepsTheBody(
      @ForAll @AlphaChars @StringLength(min = 60, max = 400) String text) {
    String body = "35=8|34=5|49=A|56=B|52=20261201-10:00:00.000|37=O1|58=" + text;
    String result = restamp(body);
    assertThat(result).contains("|37=O1|58=" + text + "|10=");
  }

  @Test
  void restampingDoesNotAllocate() {
    String wire =
        FixMessages.build("FIX.4.4", "35=D|34=7|49=A|56=B|52=20261201-10:00:00.000|11=X|55=VOD.L");
    Bytes src = FixMessages.direct(wire, 512);
    tokenizer.tokenize(src, 0, wire.length(), fields);
    AllocationGuard.assertNoAllocation(
        () -> stamper.restamp(src, 0, wire.length(), fields, NOW, out, 0));
  }
}
