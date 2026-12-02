package io.turingfix.core.collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.testkit.AllocationGuard;
import org.junit.jupiter.api.Test;

class Int2ObjectHashMapTest {

  @Test
  void putGetReplace() {
    Int2ObjectHashMap<String> map = new Int2ObjectHashMap<>();
    assertThat(map.put(35, "MsgType")).isNull();
    assertThat(map.put(34, "MsgSeqNum")).isNull();
    assertThat(map.put(35, "msgType")).isEqualTo("MsgType");
    assertThat(map.get(35)).isEqualTo("msgType");
    assertThat(map.get(36)).isNull();
    assertThat(map.size()).isEqualTo(2);
  }

  @Test
  void removeKeepsOtherKeysReachable() {
    Int2ObjectHashMap<String> map = new Int2ObjectHashMap<>(4);
    for (int i = 0; i < 200; i++) {
      map.put(i * 7, "v" + i);
    }
    for (int i = 0; i < 200; i += 2) {
      assertThat(map.remove(i * 7)).isEqualTo("v" + i);
    }
    for (int i = 1; i < 200; i += 2) {
      assertThat(map.get(i * 7)).as("key %d", i * 7).isEqualTo("v" + i);
    }
    assertThat(map.size()).isEqualTo(100);
  }

  @Test
  void growsWhenFull() {
    Int2ObjectHashMap<Integer> map = new Int2ObjectHashMap<>(4);
    int initial = map.capacity();
    for (int i = 0; i < 1_000; i++) {
      map.put(i, i);
    }
    assertThat(map.capacity()).isGreaterThan(initial);
    assertThat(map.get(999)).isEqualTo(999);
  }

  @Test
  void slotIteration() {
    Int2ObjectHashMap<String> map = new Int2ObjectHashMap<>();
    map.put(1, "a");
    map.put(2, "b");
    int seen = 0;
    for (int s = 0; s < map.capacity(); s++) {
      if (map.isSlotUsed(s)) {
        assertThat(map.valueAt(s)).isEqualTo(map.get(map.keyAt(s)));
        seen++;
      }
    }
    assertThat(seen).isEqualTo(2);
  }

  @Test
  void rejectsNullValues() {
    assertThatThrownBy(() -> new Int2ObjectHashMap<String>().put(1, null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void lookupsDoNotAllocate() {
    Int2ObjectHashMap<String> map = new Int2ObjectHashMap<>(64);
    for (int i = 0; i < 40; i++) {
      map.put(i, "x");
    }
    AllocationGuard.assertNoAllocation(
        () -> {
          for (int i = 0; i < 50; i++) {
            map.get(i);
          }
        });
  }
}
