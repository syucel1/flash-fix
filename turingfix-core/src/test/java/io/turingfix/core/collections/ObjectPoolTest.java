package io.turingfix.core.collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.testkit.AllocationGuard;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ObjectPoolTest {

  @Test
  void handsOutPrebuiltObjectsAndRunsDry() {
    AtomicInteger built = new AtomicInteger();
    ObjectPool<StringBuilder> pool = new ObjectPool<>(2, () -> {
      built.incrementAndGet();
      return new StringBuilder();
    });
    assertThat(built).hasValue(2);
    StringBuilder a = pool.acquire();
    StringBuilder b = pool.acquire();
    assertThat(a).isNotNull().isNotSameAs(b);
    assertThat(pool.acquire()).isNull();
    pool.release(a);
    assertThat(pool.acquire()).isSameAs(a);
    assertThat(built).hasValue(2);
  }

  @Test
  void detectsDoubleRelease() {
    ObjectPool<Object> pool = new ObjectPool<>(1, Object::new);
    Object o = pool.acquire();
    pool.release(o);
    assertThatThrownBy(() -> pool.release(o)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void acquireReleaseDoesNotAllocate() {
    ObjectPool<Object> pool = new ObjectPool<>(4, Object::new);
    AllocationGuard.assertNoAllocation(() -> pool.release(pool.acquire()));
  }
}
