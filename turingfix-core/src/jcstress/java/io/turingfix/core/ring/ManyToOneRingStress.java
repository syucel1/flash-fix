package io.turingfix.core.ring;

import io.turingfix.core.buffer.Bytes;
import org.openjdk.jcstress.annotations.Actor;
import org.openjdk.jcstress.annotations.Arbiter;
import org.openjdk.jcstress.annotations.Expect;
import org.openjdk.jcstress.annotations.JCStressTest;
import org.openjdk.jcstress.annotations.Outcome;
import org.openjdk.jcstress.annotations.State;
import org.openjdk.jcstress.infra.results.JJ_Result;

/** Two producers, one record each; the consumer must see both, intact, whatever the interleaving. */
@JCStressTest
@Outcome(id = "11, 22", expect = Expect.ACCEPTABLE, desc = "both records, producer 1 first")
@Outcome(id = "22, 11", expect = Expect.ACCEPTABLE, desc = "both records, producer 2 first")
@State
public class ManyToOneRingStress {

  private final ManyToOneRing ring = ManyToOneRing.allocate(1024);
  private final Bytes a = Bytes.allocateDirect(8);
  private final Bytes b = Bytes.allocateDirect(8);

  public ManyToOneRingStress() {
    a.putLongLE(0, 11);
    b.putLongLE(0, 22);
  }

  @Actor
  public void producer1() {
    ring.write(1, a, 0, 8);
  }

  @Actor
  public void producer2() {
    ring.write(1, b, 0, 8);
  }

  @Arbiter
  public void consumer(JJ_Result r) {
    long[] seen = new long[2];
    int[] n = {0};
    ring.read((t, buf, off, len) -> seen[n[0]++] = buf.getLongLE(off), 10);
    r.r1 = seen[0];
    r.r2 = seen[1];
  }
}
