package io.turingfix.core.buffer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.testkit.AllocationGuard;
import io.turingfix.testkit.Requirement;
import java.nio.ByteBuffer;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

class BytesTest {

  private final Bytes bytes = Bytes.allocateDirect(64);

  @Test
  void littleAndBigEndianLayoutsDiffer() {
    bytes.putIntLE(0, 0x01020304);
    assertThat(bytes.toByteArray(0, 4)).containsExactly(4, 3, 2, 1);

    bytes.putIntBE(8, 0x01020304);
    assertThat(bytes.toByteArray(8, 4)).containsExactly(1, 2, 3, 4);

    bytes.putShortBE(16, (short) 0xEB50);
    assertThat(bytes.getUnsignedByte(16)).isEqualTo(0xEB);
    assertThat(bytes.getShortLE(16)).isEqualTo((short) 0x50EB);
  }

  @Test
  void ignoresBufferPositionAndLimit() {
    ByteBuffer bb = bytes.byteBuffer();
    bb.position(10).limit(20);
    bytes.putLongLE(32, 42L);
    assertThat(bytes.getLongLE(32)).isEqualTo(42L);
    assertThat(bb.position()).isEqualTo(10);
    assertThat(bb.limit()).isEqualTo(20);
  }

  @Test
  void boundsAreChecked() {
    assertThatThrownBy(() -> bytes.getLongLE(60)).isInstanceOf(IndexOutOfBoundsException.class);
    assertThatThrownBy(() -> bytes.putByte(64, (byte) 1))
        .isInstanceOf(IndexOutOfBoundsException.class);
  }

  @Test
  void setMemoryFillsExactlyTheRange() {
    bytes.setMemory(3, 21, (byte) 0x7F);
    assertThat(bytes.getByte(2)).isZero();
    for (int i = 3; i < 24; i++) {
      assertThat(bytes.getByte(i)).isEqualTo((byte) 0x7F);
    }
    assertThat(bytes.getByte(24)).isZero();
  }

  @Test
  void copiesBetweenRegions() {
    Bytes other = Bytes.wrap("8=FIX.4.4".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    bytes.putBytes(5, other, 2, 7);
    assertThat(new String(bytes.toByteArray(5, 7), java.nio.charset.StandardCharsets.US_ASCII))
        .isEqualTo("FIX.4.4");
  }

  @Test
  void atomicsWorkOnDirectAlignedMemory() {
    bytes.putLongRelease(8, 10);
    assertThat(bytes.getAndAddLong(8, 5)).isEqualTo(10);
    assertThat(bytes.compareAndSetLong(8, 15, 99)).isTrue();
    assertThat(bytes.getLongAcquire(8)).isEqualTo(99);
  }

  @Test
  @Requirement("NFR-DET-01")
  void primitiveAccessDoesNotAllocate() {
    AllocationGuard.assertNoAllocation(
        () -> {
          bytes.putLongLE(0, bytes.getLongLE(0) + 1);
          bytes.putIntBE(8, bytes.getIntBE(8) + 1);
          bytes.putLongRelease(16, bytes.getLongAcquire(16) + 1);
        });
  }

  @Property
  void longRoundTripsInBothOrders(
      @ForAll long value, @ForAll @IntRange(min = 0, max = 56) int index) {
    Bytes b = Bytes.allocate(64);
    b.putLongLE(index, value);
    assertThat(b.getLongLE(index)).isEqualTo(value);
    b.putLongBE(index, value);
    assertThat(b.getLongBE(index)).isEqualTo(value);
    assertThat(b.getLongLE(index)).isEqualTo(Long.reverseBytes(value));
  }
}
