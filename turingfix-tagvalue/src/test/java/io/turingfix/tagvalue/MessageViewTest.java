package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.time.UtcTimestamps;
import io.turingfix.testkit.AllocationGuard;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MessageViewTest {

  private final SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
  private final FieldIndex index = new FieldIndex(128);
  private final MessageView view = new MessageView(128);

  private MessageView parse(String body) {
    String wire = FixMessages.build("FIX.4.4", body);
    Bytes b = FixMessages.bytes(wire);
    int n = tokenizer.tokenize(b, 0, wire.length(), index);
    assertThat(n).isPositive();
    return view.wrap(b, 0, wire.length(), index);
  }

  @Test
  void headerFieldsArePickedUpOnWrap() {
    MessageView m = parse("35=D|34=4711|43=Y|97=N|49=A|56=B|52=20261201-10:00:00");
    assertThat(m.msgType().toString()).isEqualTo("D");
    assertThat(m.isMsgType("D")).isTrue();
    assertThat(m.isMsgType("8")).isFalse();
    assertThat(m.seqNum()).isEqualTo(4711);
    assertThat(m.possDup()).isTrue();
    assertThat(m.possResend()).isFalse();
  }

  @Test
  void missingHeaderFields() {
    MessageView m = parse("49=A|56=B");
    assertThat(m.msgType().length()).isZero();
    assertThat(m.seqNum()).isEqualTo(-1);
    assertThat(m.possDup()).isFalse();
  }

  @Test
  void typedGetters() {
    MessageView m =
        parse("35=D|34=1|49=A|56=B|52=20261201-10:00:00.250|11=ORD-1|54=1|38=250|44=101.255|114=Y");
    assertThat(m.ascii(11).toString()).isEqualTo("ORD-1");
    assertThat(m.charValue(54)).isEqualTo((byte) '1');
    assertThat(m.longValue(38)).isEqualTo(250);
    assertThat(m.booleanValue(114)).isTrue();

    Decimal px = new Decimal();
    assertThat(m.decimal(44, px)).isEqualTo(Status.OK);
    assertThat(px).isEqualTo(new Decimal(101255, 3));

    long expected = Instant.parse("2026-12-01T10:00:00.250Z").toEpochMilli() * 1_000_000L;
    assertThat(m.utcTimestampNanos(52)).isEqualTo(expected);
  }

  @Test
  void absentFields() {
    MessageView m = parse("35=0|34=2|49=A|56=B");
    assertThat(m.has(58)).isFalse();
    assertThat(m.ascii(58)).isNull();
    assertThat(m.longValue(58)).isEqualTo(AsciiLongs.INVALID);
    assertThat(m.charValue(58)).isZero();
    assertThat(m.booleanValue(58)).isFalse();
    assertThat(m.decimal(58, new Decimal())).isEqualTo(Status.FIELD_NOT_FOUND);
    assertThat(m.utcTimestampNanos(58)).isEqualTo(UtcTimestamps.INVALID);
  }

  @Test
  void firstOccurrenceWinsForShortAndLongMessages() {
    MessageView shortMsg = parse("35=V|34=3|49=A|56=B|146=2|55=AAA|55=BBB");
    assertThat(shortMsg.ascii(55).toString()).isEqualTo("AAA");

    StringBuilder body = new StringBuilder("35=V|34=3|49=A|56=B|52=20261201-10:00:00|262=R1|146=5");
    for (int i = 0; i < 5; i++) {
      body.append("|55=SYM").append(i).append("|48=ID").append(i).append("|22=4");
    }
    MessageView longMsg = parse(body.toString());
    assertThat(longMsg.fieldCount()).isGreaterThan(12);
    assertThat(longMsg.ascii(55).toString()).isEqualTo("SYM0");
    assertThat(longMsg.ascii(48).toString()).isEqualTo("ID0");
    assertThat(longMsg.indexOf(9999)).isEqualTo(-1);
  }

  @Test
  void rewrapForgetsThePreviousMessage() {
    StringBuilder body = new StringBuilder("35=8|34=10|49=A|56=B|52=20261201-10:00:00");
    for (int t = 5000; t < 5020; t++) {
      body.append('|').append(t).append("=x");
    }
    parse(body.toString()).ascii(5010);

    StringBuilder other = new StringBuilder("35=8|34=11|49=A|56=B|52=20261201-10:00:00");
    for (int t = 6000; t < 6020; t++) {
      other.append('|').append(t).append("=y");
    }
    MessageView m = parse(other.toString());
    assertThat(m.has(5010)).isFalse();
    assertThat(m.ascii(6010).toString()).isEqualTo("y");
    assertThat(m.seqNum()).isEqualTo(11);
  }

  @Test
  void repeatedHeaderFieldsKeepTheFirstValue() {
    MessageView m = parse("35=D|34=5|43=Y|97=Y|49=A|56=B|35=8|34=6|43=N|97=N");
    assertThat(m.msgType().toString()).isEqualTo("D");
    assertThat(m.seqNum()).isEqualTo(5);
    assertThat(m.possDup()).isTrue();
    assertThat(m.possResend()).isTrue();

    MessageView bad = parse("35=D|34=x|49=A|56=B|34=6");
    assertThat(bad.seqNum()).isEqualTo(AsciiLongs.INVALID);
  }

  @Test
  void viewSmallerThanTheMessageFallsBackToScanning() {
    StringBuilder body = new StringBuilder("35=8|34=10|49=A|56=B");
    for (int t = 5000; t < 5100; t++) {
      body.append('|').append(t).append("=v").append(t);
    }
    String wire = FixMessages.build("FIX.4.4", body.toString());
    Bytes b = FixMessages.bytes(wire);
    assertThat(tokenizer.tokenize(b, 0, wire.length(), index)).isEqualTo(107);

    MessageView small = new MessageView(8).wrap(b, 0, wire.length(), index);
    assertThat(small.ascii(5099).toString()).isEqualTo("v5099");
    assertThat(small.has(4999)).isFalse();
  }

  @Test
  void lookupsDoNotAllocate() {
    StringBuilder body = new StringBuilder("35=8|34=10|49=A|56=B|52=20261201-10:00:00|44=1.5");
    for (int t = 5000; t < 5030; t++) {
      body.append('|').append(t).append("=").append(t);
    }
    String wire = FixMessages.build("FIX.4.4", body.toString());
    Bytes b = FixMessages.direct(wire, 1024);
    Decimal px = new Decimal();
    AllocationGuard.assertNoAllocation(
        () -> {
          tokenizer.tokenize(b, 0, wire.length(), index);
          view.wrap(b, 0, wire.length(), index);
          view.longValue(5020);
          view.decimal(44, px);
          view.ascii(49);
        });
  }
}
