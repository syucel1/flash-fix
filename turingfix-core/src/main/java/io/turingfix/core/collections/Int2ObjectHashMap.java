package io.turingfix.core.collections;

import io.turingfix.core.HotPath;
import java.util.Arrays;

/**
 * Open-addressing map from {@code int} to objects. No boxing, no entry objects, linear probing,
 * backward-shift deletion (no tombstones).
 *
 * <p>Grows when the load factor is exceeded - which allocates, so size it up front for hot-path
 * use. {@code null} values are not allowed; {@code null} marks an empty slot.
 */
@HotPath
public final class Int2ObjectHashMap<V> {

  private static final float LOAD_FACTOR = 0.6f;

  private int[] keys;
  private Object[] values;
  private int mask;
  private int size;
  private int resizeThreshold;

  public Int2ObjectHashMap() {
    this(16);
  }

  public Int2ObjectHashMap(int expectedSize) {
    int capacity = Integer.highestOneBit(Math.max(4, (int) (expectedSize / LOAD_FACTOR)) - 1) << 1;
    allocate(capacity);
  }

  private void allocate(int capacity) {
    keys = new int[capacity];
    values = new Object[capacity];
    mask = capacity - 1;
    resizeThreshold = (int) (capacity * LOAD_FACTOR);
  }

  public int size() {
    return size;
  }

  public boolean isEmpty() {
    return size == 0;
  }

  public int capacity() {
    return keys.length;
  }

  @SuppressWarnings("unchecked")
  public V get(int key) {
    int i = slot(key);
    Object v;
    while ((v = values[i]) != null) {
      if (keys[i] == key) {
        return (V) v;
      }
      i = (i + 1) & mask;
    }
    return null;
  }

  public boolean containsKey(int key) {
    return get(key) != null;
  }

  /** Returns the previous value, or null. */
  @SuppressWarnings("unchecked")
  public V put(int key, V value) {
    if (value == null) {
      throw new NullPointerException("null values are not supported");
    }
    int i = slot(key);
    Object v;
    while ((v = values[i]) != null) {
      if (keys[i] == key) {
        values[i] = value;
        return (V) v;
      }
      i = (i + 1) & mask;
    }
    keys[i] = key;
    values[i] = value;
    if (++size > resizeThreshold) {
      rehash(keys.length << 1);
    }
    return null;
  }

  @SuppressWarnings("unchecked")
  public V remove(int key) {
    int i = slot(key);
    Object v;
    while ((v = values[i]) != null) {
      if (keys[i] == key) {
        values[i] = null;
        size--;
        compactChain(i);
        return (V) v;
      }
      i = (i + 1) & mask;
    }
    return null;
  }

  public void clear() {
    if (size > 0) {
      Arrays.fill(values, null);
      size = 0;
    }
  }

  /** Iteration without iterators: walk slots 0..capacity()-1 and skip empty ones. */
  public boolean isSlotUsed(int slot) {
    return values[slot] != null;
  }

  public int keyAt(int slot) {
    return keys[slot];
  }

  @SuppressWarnings("unchecked")
  public V valueAt(int slot) {
    return (V) values[slot];
  }

  private int slot(int key) {
    // fibonacci hashing spreads sequential ids (session ids, tags) nicely
    return (key * 0x9E37_79B9) >>> 16 & mask;
  }

  // Backward-shift: after removing at 'deleted', walk the rest of the cluster and pull back any
  // entry whose home slot is at or before the hole, so lookups never stop early.
  private void compactChain(int deleted) {
    int i = (deleted + 1) & mask;
    while (values[i] != null) {
      int home = slot(keys[i]);
      if (home <= deleted && deleted <= i) {
        keys[deleted] = keys[i];
        values[deleted] = values[i];
        values[i] = null;
        deleted = i;
      }
      i = (i + 1) & mask;
    }
  }

  private void rehash(int newCapacity) {
    int[] oldKeys = keys;
    Object[] oldValues = values;
    allocate(newCapacity);
    for (int j = 0; j < oldValues.length; j++) {
      Object v = oldValues[j];
      if (v != null) {
        int i = slot(oldKeys[j]);
        while (values[i] != null) {
          i = (i + 1) & mask;
        }
        keys[i] = oldKeys[j];
        values[i] = v;
      }
    }
  }
}
