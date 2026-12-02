package io.turingfix.core.ring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.testkit.AllocationGuard;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class OneToOneRingTest {

  private final OneToOneRing ring = OneToOneRing.allocate(1024);
  private final Bytes src = Bytes.allocateDirect(256);
  private final List<String> received = new ArrayList<>();
  private final RecordHandler collect =
      (type, buf, off, len) -> received.add(type + ":" + new String(buf.toByteArray(off, len)));

  private void put(int type, String payload) {
    byte[] b = payload.getBytes();
    src.putBytes(0, b);
    assertThat(ring.write(type, src, 0, b.length)).isTrue();
  }

  @Test
  void deliversInOrder() {
    put(1, "first");
    put(2, "second");
    assertThat(ring.read(collect, 10)).isEqualTo(2);
    assertThat(received).containsExactly("1:first", "2:second");
    assertThat(ring.size()).isZero();
  }

  @Test
  void respectsReadLimit() {
    put(1, "a");
    put(1, "b");
    put(1, "c");
    assertThat(ring.read(collect, 2)).isEqualTo(2);
    assertThat(ring.read(collect, 2)).isEqualTo(1);
    assertThat(received).containsExactly("1:a", "1:b", "1:c");
  }

  @Test
  void wrapsAroundWithPadding() {
    // 100 byte payloads -> 112 byte records, so the 10th write has to wrap
    String payload = "x".repeat(100);
    for (int round = 0; round < 50; round++) {
      put(3, payload);
      put(3, payload);
      while (ring.size() > 0) {
        ring.read(collect, 10);
      }
    }
    assertThat(received).hasSize(100).allMatch(s -> s.equals("3:" + payload));
  }

  @Test
  void reportsFullInsteadOfOverwriting() {
    int written = 0;
    while (ring.write(1, src, 0, 100)) {
      written++;
    }
    assertThat(written).isEqualTo(1024 / 112);
    ring.read(collect, 1);
    assertThat(ring.write(1, src, 0, 100)).isTrue();
  }

  @Test
  void validatesInput() {
    assertThatThrownBy(() -> ring.write(0, src, 0, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ring.write(1, src, 0, ring.maxPayloadLength() + 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OneToOneRing(Bytes.allocateDirect(1000)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void writeAndReadDoNotAllocate() {
    RecordHandler noop = (type, buf, off, len) -> {};
    AllocationGuard.assertNoAllocation(
        () -> {
          ring.write(7, src, 0, 40);
          ring.read(noop, 10);
        });
  }
}
