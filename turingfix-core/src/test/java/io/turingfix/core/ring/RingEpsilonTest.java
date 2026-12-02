package io.turingfix.core.ring;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Pushes far more data through the rings than the 256m Epsilon heap could hold if anything
 * allocated per record.
 */
@Tag("epsilon")
class RingEpsilonTest {

  private long sum;

  @Test
  void millionsOfRecordsOnATinyHeap() {
    OneToOneRing spsc = OneToOneRing.allocate(64 * 1024);
    ManyToOneRing mpsc = ManyToOneRing.allocate(64 * 1024);
    Bytes src = Bytes.allocateDirect(64);
    RecordHandler handler = (t, b, o, l) -> sum += b.getLongLE(o);
    for (long i = 0; i < 10_000_000; i++) {
      src.putLongLE(0, 1);
      spsc.write(1, src, 0, 48);
      mpsc.write(1, src, 0, 48);
      if ((i & 63) == 0) {
        spsc.read(handler, 100);
        mpsc.read(handler, 100);
      }
    }
    assertThat(sum).isPositive();
  }
}
