package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.Status;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import io.turingfix.testkit.Requirement;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

@Requirement("FR-COD-01")
class FramerTest {

  private static final String HEARTBEAT =
      FixMessages.build("FIX.4.4", "35=0|34=12|49=CLIENT|56=BROKER|52=20261201-10:00:00.000");
  private static final String ORDER =
      FixMessages.build(
          "FIX.4.4",
          "35=D|34=13|49=CLIENT|56=BROKER|52=20261201-10:00:00.001|11=ORD-1|55=VOD.L|54=1|38=100|40=2|44=72.15");

  private final Framer framer = new Framer(65_536, true);

  @Test
  void framesACompleteMessage() {
    Bytes b = FixMessages.bytes(HEARTBEAT);
    assertThat(framer.frame(b, 0, HEARTBEAT.length())).isEqualTo(HEARTBEAT.length());
  }

  @Test
  void asksForMoreUntilTheWholeMessageIsThere() {
    Bytes b = FixMessages.bytes(ORDER);
    for (int available = 0; available < ORDER.length(); available++) {
      assertThat(framer.frame(b, 0, available)).as("with %d bytes", available).isZero();
    }
    assertThat(framer.frame(b, 0, ORDER.length())).isEqualTo(ORDER.length());
  }

  @Test
  void backToBackMessages() {
    Bytes b = FixMessages.bytes(HEARTBEAT + ORDER);
    int first = framer.frame(b, 0, HEARTBEAT.length() + ORDER.length());
    assertThat(first).isEqualTo(HEARTBEAT.length());
    assertThat(framer.frame(b, first, ORDER.length())).isEqualTo(ORDER.length());
  }

  @Test
  void skipsGarbageUpToTheNextMessage() {
    String wire = "junk\u0001junk" + HEARTBEAT;
    Bytes b = FixMessages.bytes(wire);
    assertThat(framer.frame(b, 0, wire.length())).isEqualTo(Status.GARBLED);
    int skip = framer.skipLength();
    assertThat(skip).isEqualTo(wire.indexOf("8=FIX"));
    assertThat(framer.frame(b, skip, wire.length() - skip)).isEqualTo(HEARTBEAT.length());
  }

  @Test
  void badChecksumIsGarbled() {
    String bad = HEARTBEAT.substring(0, HEARTBEAT.length() - 4) + "999\u0001";
    Bytes b = FixMessages.bytes(bad);
    assertThat(framer.frame(b, 0, bad.length())).isEqualTo(Status.GARBLED);
    assertThat(framer.skipLength()).isEqualTo(bad.length());
    // ... unless checksum validation is off
    assertThat(new Framer(65_536, false).frame(b, 0, bad.length())).isEqualTo(bad.length());
  }

  @Test
  void wrongBodyLengthIsGarbled() {
    int bodyLength = Integer.parseInt(HEARTBEAT.split("\u0001")[1].substring(2));
    String bad = HEARTBEAT.replace("\u00019=" + bodyLength, "\u00019=" + (bodyLength - 1));
    Bytes b = FixMessages.bytes(bad + HEARTBEAT);
    int r = framer.frame(b, 0, bad.length() + HEARTBEAT.length());
    assertThat(r).isEqualTo(Status.GARBLED);
  }

  @Test
  @Requirement("NFR-SEC-01")
  void rejectsOversizedBodyBeforeWaitingForIt() {
    String header = "8=FIX.4.4\u00019=9999999\u000135=D\u0001";
    Bytes b = FixMessages.bytes(header);
    Framer small = new Framer(4096, true);
    assertThat(small.frame(b, 0, header.length())).isEqualTo(Status.MESSAGE_TOO_LARGE);
    assertThat(small.skipLength()).isEqualTo("8=FIX.4.4\u00019=9999999\u0001".length());
  }

  @Test
  void anySplitOfAStreamFramesTheSameMessages() {
    String stream = HEARTBEAT + ORDER + HEARTBEAT + ORDER + ORDER;
    byte[] raw = stream.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
    Random random = new Random(42);
    for (int trial = 0; trial < 200; trial++) {
      Bytes recv = Bytes.allocateDirect(4096);
      List<Integer> lengths = new ArrayList<>();
      int written = 0;
      int consumed = 0;
      while (written < raw.length) {
        int chunk = Math.min(raw.length - written, 1 + random.nextInt(40));
        recv.putBytes(written, raw, written, chunk);
        written += chunk;
        int n;
        while ((n = framer.frame(recv, consumed, written - consumed)) > 0) {
          lengths.add(n);
          consumed += n;
        }
        assertThat(n).isZero();
      }
      assertThat(lengths)
          .containsExactly(
              HEARTBEAT.length(), ORDER.length(), HEARTBEAT.length(), ORDER.length(), ORDER.length());
    }
  }

  @Test
  void framingDoesNotAllocate() {
    Bytes b = FixMessages.direct(ORDER, 512);
    AllocationGuard.assertNoAllocation(() -> framer.frame(b, 0, ORDER.length()));
  }
}
