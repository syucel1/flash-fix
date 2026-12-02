package io.turingfix.core.ring;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class ManyToOneRingTest {

  @Test
  void singleThreadedRoundTrip() {
    ManyToOneRing ring = ManyToOneRing.allocate(4096);
    Bytes src = Bytes.allocateDirect(8);
    for (long i = 0; i < 1000; i++) {
      src.putLongLE(0, i);
      assertThat(ring.write(1, src, 0, 8)).isTrue();
      long[] seen = {-1};
      while (ring.size() > 0) {
        ring.read((t, b, o, l) -> seen[0] = b.getLongLE(o), 10);
      }
      assertThat(seen[0]).isEqualTo(i);
    }
  }

  @Test
  @Timeout(30)
  void keepsPerProducerOrderUnderContention() throws Exception {
    ManyToOneRing ring = ManyToOneRing.allocate(16 * 1024);
    int producers = 4;
    long perProducer = 200_000;
    CountDownLatch start = new CountDownLatch(1);
    Thread[] threads = new Thread[producers];
    for (int p = 0; p < producers; p++) {
      final int id = p;
      threads[p] =
          new Thread(
              () -> {
                Bytes src = Bytes.allocateDirect(16);
                try {
                  start.await();
                } catch (InterruptedException e) {
                  return;
                }
                for (long i = 0; i < perProducer; i++) {
                  src.putLongLE(0, i);
                  src.putIntLE(8, id);
                  while (!ring.write(1, src, 0, 12)) {
                    Thread.onSpinWait();
                  }
                }
              },
              "producer-" + p);
      threads[p].start();
    }
    long[] next = new long[producers];
    long[] errors = {0};
    long total = 0;
    long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
    start.countDown();
    while (total < producers * perProducer && System.nanoTime() < deadline) {
      total +=
          ring.read(
              (t, b, o, l) -> {
                int id = b.getIntLE(o + 8);
                if (b.getLongLE(o) != next[id]++) {
                  errors[0]++;
                }
              },
              256);
    }
    for (Thread t : threads) {
      t.join();
    }
    assertThat(total).isEqualTo(producers * perProducer);
    assertThat(errors[0]).isZero();
  }
}
