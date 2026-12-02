package io.turingfix.core.collections;

import io.turingfix.core.HotPath;
import java.util.Arrays;

/** Growable list of primitive ints. Pre-size it if used on the hot path. */
@HotPath
public final class IntArrayList {

  private int[] elements;
  private int size;

  public IntArrayList() {
    this(16);
  }

  public IntArrayList(int initialCapacity) {
    elements = new int[Math.max(1, initialCapacity)];
  }

  public int size() {
    return size;
  }

  public boolean isEmpty() {
    return size == 0;
  }

  public void add(int value) {
    if (size == elements.length) {
      elements = Arrays.copyOf(elements, elements.length << 1);
    }
    elements[size++] = value;
  }

  public int get(int index) {
    if (index >= size) {
      throw new IndexOutOfBoundsException(index);
    }
    return elements[index];
  }

  public void set(int index, int value) {
    if (index >= size) {
      throw new IndexOutOfBoundsException(index);
    }
    elements[index] = value;
  }

  public int removeLast() {
    if (size == 0) {
      throw new IllegalStateException("empty");
    }
    return elements[--size];
  }

  public boolean contains(int value) {
    for (int i = 0; i < size; i++) {
      if (elements[i] == value) {
        return true;
      }
    }
    return false;
  }

  public void clear() {
    size = 0;
  }

  public int[] toArray() {
    return Arrays.copyOf(elements, size);
  }
}
