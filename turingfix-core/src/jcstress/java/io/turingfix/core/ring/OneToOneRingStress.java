package io.turingfix.core.ring;

import io.turingfix.core.buffer.Bytes;
import org.openjdk.jcstress.annotations.Actor;
import org.openjdk.jcstress.annotations.Expect;
import org.openjdk.jcstress.annotations.JCStressTest;
import org.openjdk.jcstress.annotations.Outcome;
import org.openjdk.jcstress.annotations.State;
import org.openjdk.jcstress.infra.results.J_Result;

/**
 * Consumer racing a producer: it may see nothing yet, or the complete record - never a torn one.
 */
@JCStressTest
@Outcome(id = "0", expect = Expect.ACCEPTABLE, desc = "record not visible yet")
@Outcome(id = "4242424242", expect = Expect.ACCEPTABLE, desc = "complete record")
@State
public class OneToOneRingStress {

  private final OneToOneRing ring = OneToOneRing.allocate(1024);
  private final Bytes src = Bytes.allocateDirect(8);

  public OneToOneRingStress() {
    src.putLongLE(0, 4_242_424_242L);
  }

  @Actor
  public void producer() {
    ring.write(1, src, 0, 8);
  }

  @Actor
  public void consumer(J_Result r) {
    ring.read((t, buf, off, len) -> r.r1 = buf.getLongLE(off), 1);
  }
}
