package io.turingfix.observability.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.time.ManualClock;
import io.turingfix.observability.metrics.MetricRegistry;
import io.turingfix.observability.prometheus.PrometheusTextFormat;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.testkit.AllocationGuard;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordingTest {

  private static final long T0 = 1_796_119_200_123_456_789L; // 2026-12-01T10:00:00.123456789Z
  private static final String ORDER = FixMessages.build("FIX.4.4", "35=D|49=C|56=B|34=12|52=20261201-10:00:00|11=O1|55=VOD.L");

  @TempDir Path dir;
  private final ManualClock clock = new ManualClock(T0);
  private final ManyToOneRing ring = ManyToOneRing.allocate(256 * 1024);
  private final EventRecorder recorder = new EventRecorder(ring, clock, 1024);
  private final Bytes order = FixMessages.bytes(ORDER);
  private RecordingWriter writer;

  @BeforeEach
  void open() throws Exception {
    writer = new RecordingWriter(new RecordingWriter.Config(dir, "recording", 64 * 1024, 3, false), ring, clock);
  }

  @AfterEach
  void close() throws Exception {
    writer.close();
  }

  @Test
  void everyEventTypeRoundTrips() throws Exception {
    recorder.messageIn(1, 12, order, 0, ORDER.length());
    recorder.reject(1, 13, 5, 54, "Value is incorrect");
    recorder.sessionState(1, 4, "LOGGED_ON");
    recorder.sequenceGap(2, 10, 15);
    recorder.mark(0, "market open");
    recorder.messageOut(2, 7, order, 0, ORDER.length());
    recorder.garbled(2, order, 0, 10);
    recorder.error(2, "disconnected");
    assertThat(writer.drain(100)).isEqualTo(8);

    List<RecordedEventCopy> events = new ArrayList<>();
    RecordingReader.read(dir, "recording", e -> events.add(RecordedEventCopy.of(e)));
    assertThat(events).extracting(RecordedEventCopy::type)
        .containsExactly(
            EventType.MESSAGE_IN, EventType.REJECT, EventType.SESSION_STATE, EventType.SEQUENCE_GAP,
            EventType.MARK, EventType.MESSAGE_OUT, EventType.GARBLED, EventType.ERROR);
    RecordedEventCopy in = events.get(0);
    assertThat(in.timestamp()).isEqualTo(T0);
    assertThat(in.session()).isEqualTo(1);
    assertThat(in.a()).isEqualTo(12);
    assertThat(in.text()).isEqualTo(FixMessages.readable(ORDER));
    assertThat(events.get(1).reason()).isEqualTo(5);
    assertThat(events.get(1).refTag()).isEqualTo(54);
    assertThat(events.get(3).a()).isEqualTo(15);
    assertThat(events.get(3).b()).isEqualTo(10);
    assertThat(events.get(6).text()).isEqualTo("8=FIX.4.4|");
  }

  /** Copy of an event for assertions outside the callback. */
  record RecordedEventCopy(EventType type, long timestamp, int session, int a, long b, int reason, int refTag, String text, boolean truncated) {
    static RecordedEventCopy of(RecordedEvent e) {
      return new RecordedEventCopy(e.type(), e.timestampNanos(), e.session(), e.a(), e.b(), e.rejectReason(), e.rejectRefTag(), e.payloadText(), e.truncated());
    }
  }

  @Test
  void longPayloadsAreTruncatedAndFlagged() throws Exception {
    EventRecorder small = new EventRecorder(ring, clock, 20);
    small.messageIn(3, 1, order, 0, ORDER.length());
    small.mark(3, "non-ascii é text");
    writer.drain(10);
    List<RecordedEventCopy> events = new ArrayList<>();
    RecordingReader.read(dir, "recording", e -> events.add(RecordedEventCopy.of(e)));
    assertThat(events.get(0).truncated()).isTrue();
    assertThat(events.get(0).text()).hasSize(20);
    assertThat(events.get(1).text()).isEqualTo("non-ascii ? text");
  }

  @Test
  void fullRingDropsInsteadOfBlocking() {
    ManyToOneRing tiny = ManyToOneRing.allocate(4096);
    EventRecorder r = new EventRecorder(tiny, clock, 400);
    int accepted = 0;
    for (int i = 0; i < 100; i++) {
      if (r.messageIn(9, i, order, 0, ORDER.length())) {
        accepted++;
      }
    }
    assertThat(accepted).isPositive().isLessThan(100);
    assertThat(r.dropped()).isEqualTo(100 - accepted);
    assertThat(r.recorded()).isEqualTo(accepted);
  }

  @Test
  void segmentsRollOverAndOldOnesAreDeleted() throws Exception {
    for (int i = 0; i < 3000; i++) {
      recorder.messageIn(4, i, order, 0, ORDER.length());
      if (i % 200 == 0) {
        writer.drain(10_000);
      }
    }
    writer.drain(10_000);
    assertThat(writer.segmentsCreated()).isGreaterThan(3);
    List<Path> files = RecordingWriter.segments(dir, "recording");
    assertThat(files).hasSize(3);
    assertThat(files.get(0).getFileName().toString()).isEqualTo(RecordingFormat.fileName("recording", writer.segmentsCreated() - 2));

    // what's left is a contiguous tail ending at the last event
    long[] count = {0};
    int[] last = {-1};
    RecordingReader.read(dir, "recording", e -> {
      if (last[0] >= 0) {
        assertThat(e.a()).isEqualTo(last[0] + 1);
      }
      last[0] = e.a();
      count[0]++;
      return true;
    });
    assertThat(last[0]).isEqualTo(2999);
    assertThat(count[0]).isGreaterThan(1000);
  }

  @Test
  void aNewWriterContinuesAfterExistingSegments() throws Exception {
    recorder.mark(0, "first run");
    writer.close();
    writer = new RecordingWriter(new RecordingWriter.Config(dir, "recording", 64 * 1024, 3, false), ring, clock);
    recorder.mark(0, "second run");
    writer.drain(10);
    assertThat(RecordingWriter.segments(dir, "recording")).hasSize(2);
    assertThat(RecordingReader.summarize(dir, "recording")).containsExactly("MARK 0 first run", "MARK 0 second run");
  }

  @Test
  void aTornLastRecordIsIgnored() throws Exception {
    recorder.mark(0, "complete");
    recorder.mark(0, "torn");
    writer.drain(10);
    Path file = RecordingWriter.segments(dir, "recording").get(0);
    // cut the file in the middle of the second record, as a crash during a write would
    long cut = RecordingFormat.FILE_HEADER + RecordingFormat.align(RecordingFormat.RECORD_HEADER + EventLayout.HEADER + 8) + 20;
    try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
      raf.setLength(cut);
    }
    assertThat(RecordingReader.summarize(dir, "recording")).containsExactly("MARK 0 complete");
  }

  @Test
  void rejectsForeignFiles() throws Exception {
    Path bogus = dir.resolve("recording-000099.tfxr");
    Files.write(bogus, new byte[128]);
    assertThatThrownBy(() -> RecordingReader.readSegment(bogus, e -> true)).hasMessageContaining("bad magic");
  }

  @Test
  void dumpTool() throws Exception {
    recorder.messageIn(1, 12, order, 0, ORDER.length());
    recorder.reject(1, 13, 5, 54, null);
    recorder.sessionState(2, 4, "LOGGED_ON");
    writer.drain(10);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    long n = RecordingTool.dump(dir, "recording", 1, null, 100, new PrintStream(out, true, StandardCharsets.UTF_8));
    assertThat(n).isEqualTo(2);
    assertThat(out.toString(StandardCharsets.UTF_8).lines().toList())
        .containsExactly(
            "20261201-10:00:00.123456789 IN       s=1 seq=12  " + FixMessages.readable(ORDER),
            "20261201-10:00:00.123456789 REJECT   s=1 seq=13 reason=5 (Value is incorrect (out of range) for this tag) tag=54");
  }

  @Test
  void metrics() throws Exception {
    MetricRegistry registry = new MetricRegistry("turingfix_", io.turingfix.observability.metrics.Labels.NONE);
    RecordingMetrics.register(registry, "main", recorder);
    RecordingMetrics.register(registry, writer);
    recorder.mark(0, "x");
    writer.drain(10);
    assertThat(PrometheusTextFormat.write(registry))
        .contains("turingfix_recorder_events_total{recorder=\"main\"} 1")
        .contains("turingfix_recorder_dropped_total{recorder=\"main\"} 0")
        .contains("turingfix_recording_events_written_total 1");
  }

  @Test
  void recordingDoesNotAllocate() {
    ManyToOneRing big = ManyToOneRing.allocate(1 << 20);
    EventRecorder r = new EventRecorder(big, clock, 1024);
    Bytes direct = FixMessages.direct(ORDER, 512);
    AllocationGuard.assertNoAllocation(
        () -> {
          r.messageIn(1, 1, direct, 0, ORDER.length());
          big.read((t, b, o, l) -> {}, 16);
        });
  }
}
