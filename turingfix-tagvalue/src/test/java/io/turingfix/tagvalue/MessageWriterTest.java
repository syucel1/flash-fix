package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.testkit.AllocationGuard;
import java.time.Instant;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;
import org.junit.jupiter.api.Test;

class MessageWriterTest {

  private final Bytes buffer = Bytes.allocateDirect(8192);
  private final MessageWriter writer = new MessageWriter();

  private String written(int length) {
    return FixMessages.readable(buffer, writer.messageOffset(), length);
  }

  @Test
  void writesTheSameBytesAsTheTestBuilder() {
    long sendingTime = Instant.parse("2026-12-01T10:00:00.123Z").toEpochMilli() * 1_000_000L;
    int len =
        writer
            .begin(buffer, 0, "FIX.4.4", "D")
            .putAscii(Tags.SENDER_COMP_ID, "A")
            .putAscii(Tags.TARGET_COMP_ID, "B")
            .putLong(Tags.MSG_SEQ_NUM, 12)
            .putUtcTimestamp(Tags.SENDING_TIME, sendingTime, TimestampPrecision.MILLIS)
            .putAscii(11, "ORD-1")
            .putChar(54, '1')
            .putDecimal(44, new Decimal(101255, 3))
            .putBoolean(114, true)
            .finish();

    String expected =
        FixMessages.build(
            "FIX.4.4",
            "35=D|49=A|56=B|34=12|52=20261201-10:00:00.123|11=ORD-1|54=1|44=101.255|114=Y");
    assertThat(written(len)).isEqualTo(FixMessages.readable(expected));
  }

  @Test
  void headerIsRightAlignedAgainstTheBody() {
    int len = writer.begin(buffer, 100, "FIXT.1.1", "0").finish();
    int gap = MessageWriter.headerReserve("FIXT.1.1");
    assertThat(writer.messageOffset()).isGreaterThan(100).isLessThan(100 + gap);
    assertThat(writer.messageOffset() + len).isEqualTo(100 + gap + "35=0|".length() + 7);
    assertThat(written(len)).startsWith("8=FIXT.1.1|9=5|35=0|");
  }

  @Test
  void dataFieldsCanCarrySoh() {
    Bytes raw = FixMessages.bytes("a\u0001b=c");
    int len = writer.begin(buffer, 0, "FIX.4.4", "B").putData(95, 96, raw, 0, 5).finish();
    assertThat(written(len)).contains("95=5|96=a|b=c|");

    FieldIndex index = new FieldIndex(16);
    int n =
        new SwarTokenizer(DataFieldTags.defaults())
            .tokenize(buffer, writer.messageOffset(), len, index);
    assertThat(n).isEqualTo(6);
    assertThat(index.valueLength(index.indexOf(96))).isEqualTo(5);
  }

  @Test
  void negativeAndZeroValues() {
    int len =
        writer
            .begin(buffer, 0, "FIX.4.2", "8")
            .putLong(14, 0)
            .putLong(1000, -42)
            .putDecimal(6, new Decimal(-5, 1))
            .finish();
    assertThat(written(len)).contains("|14=0|1000=-42|6=-0.5|");
  }

  @Test
  void overflowingTheBufferThrows() {
    Bytes small = Bytes.allocate(64);
    writer.begin(small, 0, "FIX.4.4", "0");
    assertThatThrownBy(() -> writer.putAscii(58, "x".repeat(64)))
        .isInstanceOf(IndexOutOfBoundsException.class);
  }

  @Test
  void copiesFieldsFromAnInboundMessage() {
    String order = FixMessages.build("FIX.4.4", "35=D|34=3|49=C|56=B|11=ORD-77|55=VOD.L|54=2");
    Bytes in = FixMessages.bytes(order);
    FieldIndex index = new FieldIndex(32);
    new SwarTokenizer(DataFieldTags.defaults()).tokenize(in, 0, order.length(), index);
    MessageView view = new MessageView(32).wrap(in, 0, order.length(), index);

    int len =
        writer
            .begin(buffer, 0, "FIX.4.4", "8")
            .copyFrom(view, 11)
            .putAscii(55, view.ascii(55))
            .copyFrom(view, 9999)
            .putAscii(58, "plain string")
            .finish();
    assertThat(written(len)).contains("|35=8|11=ORD-77|55=VOD.L|58=plain string|10=");
  }

  @Test
  void writingAfterFinishOrBeforeBeginThrows() {
    MessageWriter fresh = new MessageWriter();
    assertThatThrownBy(() -> fresh.putLong(34, 1)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(fresh::finish).isInstanceOf(IllegalStateException.class);

    writer.begin(buffer, 0, "FIX.4.4", "0").finish();
    assertThatThrownBy(() -> writer.putLong(34, 2))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("finished");
    assertThatThrownBy(writer::finish).isInstanceOf(IllegalStateException.class);
  }

  @Property(tries = 500)
  void roundTripsThroughFramerTokenizerAndView(
      @ForAll @IntRange(min = 1, max = 999_999) int seqNum,
      @ForAll @AlphaChars @StringLength(min = 1, max = 40) String text,
      @ForAll @IntRange(min = 0, max = 40) int padFields) {
    writer
        .begin(buffer, 0, "FIX.4.4", "B")
        .putAscii(Tags.SENDER_COMP_ID, "SENDER")
        .putAscii(Tags.TARGET_COMP_ID, "TARGET")
        .putLong(Tags.MSG_SEQ_NUM, seqNum)
        .putAscii(58, text);
    for (int i = 0; i < padFields; i++) {
      writer.putLong(5000 + i, i);
    }
    int len = writer.finish();
    int off = writer.messageOffset();

    assertThat(new Framer(8192, true).frame(buffer, off, len)).isEqualTo(len);

    FieldIndex index = new FieldIndex(128);
    assertThat(new SwarTokenizer(DataFieldTags.defaults()).tokenize(buffer, off, len, index))
        .isEqualTo(8 + padFields);
    MessageView view = new MessageView(128).wrap(buffer, off, len, index);
    assertThat(view.seqNum()).isEqualTo(seqNum);
    assertThat(view.ascii(58).toString()).isEqualTo(text);
    int bodyFrom = view.valueOffset(2) - "35=".length();
    int trailerAt = off + len - "10=nnn|".length();
    assertThat(view.longValue(Tags.BODY_LENGTH)).isEqualTo(trailerAt - bodyFrom);
  }

  @Test
  void writingDoesNotAllocate() {
    Decimal px = new Decimal(7215, 2);
    AllocationGuard.assertNoAllocation(
        () ->
            writer
                .begin(buffer, 0, "FIX.4.4", "D")
                .putAscii(Tags.SENDER_COMP_ID, "A")
                .putAscii(Tags.TARGET_COMP_ID, "B")
                .putLong(Tags.MSG_SEQ_NUM, 1234)
                .putUtcTimestamp(Tags.SENDING_TIME, 1_796_119_200_000_000_000L, TimestampPrecision.MICROS)
                .putDecimal(44, px)
                .finish());
  }
}
