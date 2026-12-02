package io.turingfix.testkit;

import java.lang.management.ManagementFactory;

/**
 * Fails a test when the code under test allocates on the calling thread.
 *
 * <p>Uses the per-thread allocation counter from {@code com.sun.management.ThreadMXBean}, which is
 * exact for the current thread (it includes the partially used TLAB). The action is run a few times
 * first so class loading, lambda linkage and JIT deopts don't show up as false positives.
 *
 * <pre>{@code
 * AllocationGuard.assertNoAllocation(() -> decoder.decode(buffer, 0, length));
 * }</pre>
 */
public final class AllocationGuard {

  private static final com.sun.management.ThreadMXBean THREADS =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  private static final int DEFAULT_WARM_UP = 5;
  private static final int DEFAULT_RUNS = 100;

  static {
    if (!THREADS.isThreadAllocatedMemorySupported()) {
      throw new IllegalStateException("thread allocation accounting not supported by this JVM");
    }
    THREADS.setThreadAllocatedMemoryEnabled(true);
  }

  private AllocationGuard() {}

  /** Bytes allocated so far by the current thread. */
  public static long allocatedBytes() {
    return THREADS.getCurrentThreadAllocatedBytes();
  }

  public static void assertNoAllocation(Runnable action) {
    assertNoAllocation(action, DEFAULT_WARM_UP, DEFAULT_RUNS);
  }

  public static void assertNoAllocation(Runnable action, int warmUpRuns, int measuredRuns) {
    for (int i = 0; i < warmUpRuns; i++) {
      action.run();
    }
    long before = allocatedBytes();
    for (int i = 0; i < measuredRuns; i++) {
      action.run();
    }
    long allocated = allocatedBytes() - before;
    if (allocated > 0) {
      throw new AssertionError(
          "expected no allocation but "
              + allocated
              + " bytes were allocated over "
              + measuredRuns
              + " runs (~"
              + (allocated / measuredRuns)
              + " bytes/run)");
    }
  }

  /** Runs the action once and returns how many bytes it allocated. Handy in benchmarks. */
  public static long measure(Runnable action) {
    long before = allocatedBytes();
    action.run();
    return allocatedBytes() - before;
  }
}
