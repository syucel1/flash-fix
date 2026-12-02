package io.turingfix.core.collections;

import io.turingfix.core.HotPath;
import java.util.function.Supplier;

/**
 * Fixed-size pool of pre-built objects. {@link #acquire()} returns {@code null} when empty rather
 * than allocating a new one - the caller decides whether that's back-pressure or a bug.
 *
 * <p>Single-threaded by design (one pool per shard).
 */
@HotPath
public final class ObjectPool<T> {

  private final Object[] free;
  private int available;

  public ObjectPool(int capacity, Supplier<? extends T> factory) {
    free = new Object[capacity];
    for (int i = 0; i < capacity; i++) {
      free[i] = factory.get();
    }
    available = capacity;
  }

  @SuppressWarnings("unchecked")
  public T acquire() {
    if (available == 0) {
      return null;
    }
    T t = (T) free[--available];
    free[available] = null;
    return t;
  }

  public void release(T item) {
    if (available == free.length) {
      throw new IllegalStateException("pool overflow - released more than acquired?");
    }
    free[available++] = item;
  }

  public int available() {
    return available;
  }

  public int capacity() {
    return free.length;
  }
}
