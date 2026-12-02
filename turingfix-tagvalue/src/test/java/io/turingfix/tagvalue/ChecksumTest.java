package io.turingfix.tagvalue;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;
import org.junit.jupiter.api.Test;

class ChecksumTest {

  @Test
  void knownValue() {
    // classic example from the FIX spec appendix
    String wire = FixMessages.build("FIX.4.2", "35=0|49=SENDER|56=TARGET|34=1|52=20000101-00:00:00");
    Bytes b = FixMessages.bytes(wire);
    int checksumAt = wire.length() - 7;
    int expected = Integer.parseInt(wire.substring(checksumAt + 3, checksumAt + 6));
    assertThat(Checksum.compute(b, 0, checksumAt)).isEqualTo(expected);
  }

  @Property
  void matchesByteAtATime(@ForAll @Size(max = 512) byte[] data) {
    Bytes b = Bytes.wrap(data);
    assertThat(Checksum.compute(b, 0, data.length))
        .isEqualTo(Checksum.computeSimple(b, 0, data.length));
  }

  @Test
  void unalignedOffsets() {
    byte[] data = new byte[100];
    for (int i = 0; i < data.length; i++) {
      data[i] = (byte) (i * 31);
    }
    Bytes b = Bytes.wrap(data);
    for (int off = 0; off < 9; off++) {
      assertThat(Checksum.compute(b, off, 80)).isEqualTo(Checksum.computeSimple(b, off, 80));
    }
  }
}
