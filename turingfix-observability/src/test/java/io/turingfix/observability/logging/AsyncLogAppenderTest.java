package io.turingfix.observability.logging;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.time.ManualClock;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.observability.recording.EventRecorder;
import io.turingfix.observability.recording.RecordingWriter;
import io.turingfix.tagvalue.FixMessages;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AsyncLogAppenderTest {

  private static final long T0 = 1_796_119_200_123_456_789L;

  @TempDir Path dir;

  private static Bytes line(String s) {
    return Bytes.wrap(s.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void linesReachTheFileInOrder() throws Exception {
    Path file = dir.resolve("turingfix-messages.ndjson");
    try (AsyncLogAppender appender = new AsyncLogAppender(new RollingFileSink(file, 1 << 20, 3), 64 * 1024)) {
      for (int i = 0; i < 100; i++) {
        Bytes l = line("{\"n\":" + i + "}\n");
        assertThat(appender.append(l, 0, l.capacity())).isTrue();
      }
      appender.drain();
      assertThat(appender.written()).isEqualTo(100);
    }
    List<String> lines = Files.readAllLines(file);
    assertThat(lines).hasSize(100).startsWith("{\"n\":0}").endsWith("{\"n\":99}");
  }

  @Test
  void backgroundThreadWritesAndCloseFlushes() throws Exception {
    Path file = dir.resolve("bg.ndjson");
    AsyncLogAppender appender = new AsyncLogAppender(new RollingFileSink(file, 1 << 20, 3), 64 * 1024).start();
    Bytes l = line("{\"x\":1}\n");
    for (int i = 0; i < 500; i++) {
      appender.append(l, 0, l.capacity());
    }
    appender.close();
    assertThat(Files.readAllLines(file)).hasSize(500);
  }

  @Test
  void fullRingDropsAndTooLongLinesAreRefused() throws Exception {
    try (AsyncLogAppender appender = new AsyncLogAppender(new RollingFileSink(dir.resolve("d.ndjson"), 1 << 20, 3), 4096)) {
      Bytes l = line("{\"padding\":\"" + "x".repeat(200) + "\"}\n");
      int ok = 0;
      for (int i = 0; i < 100; i++) {
        if (appender.append(l, 0, l.capacity())) {
          ok++;
        }
      }
      assertThat(ok).isLessThan(100);
      assertThat(appender.dropped()).isEqualTo(100 - ok);
      Bytes huge = line("x".repeat(5000));
      assertThat(appender.append(huge, 0, huge.capacity())).isFalse();
    }
  }

  @Test
  void filesRollLikeLogrotate() throws Exception {
    Path file = dir.resolve("roll.ndjson");
    RollingFileSink sink = new RollingFileSink(file, 2048, 2);
    try (AsyncLogAppender appender = new AsyncLogAppender(sink, 64 * 1024)) {
      Bytes l = line("{\"data\":\"" + "y".repeat(90) + "\"}\n"); // 102 bytes
      for (int i = 0; i < 100; i++) {
        appender.append(l, 0, l.capacity());
        if (i % 10 == 9) {
          appender.drain();
        }
      }
    }
    assertThat(sink.rotations()).isGreaterThanOrEqualTo(2);
    assertThat(sink.rolled(1)).exists();
    assertThat(sink.rolled(2)).exists();
    assertThat(sink.rolled(3)).doesNotExist();
    assertThat(Files.size(file)).isLessThanOrEqualTo(2048);
    assertThat(sink.rolled(1).getFileName().toString()).isEqualTo("roll.1.ndjson");
  }

  @Test
  void fixMessageLogEndToEnd() throws Exception {
    Path file = dir.resolve("messages.ndjson");
    EcsMessageEncoder encoder = new EcsMessageEncoder(16 * 1024, "turingfix", "engine-1", BundledDictionaries.load(Version.FIX44), true, false);
    String wire = FixMessages.build("FIX.4.4", "35=0|49=A|56=B|34=7|52=20261201-10:00:00");
    try (AsyncLogAppender appender = new AsyncLogAppender(new RollingFileSink(file, 1 << 20, 3), 64 * 1024)) {
      FixMessageLog log = new FixMessageLog(encoder, appender, new ManualClock(T0));
      assertThat(log.inbound("A->B", FixMessages.bytes(wire), 0, wire.length())).isTrue();
      assertThat(log.outbound("A->B", FixMessages.bytes(wire), 0, wire.length())).isTrue();
    }
    List<String> lines = Files.readAllLines(file);
    assertThat(lines).hasSize(2);
    assertThat(JsonCheck.get(JsonCheck.object(lines.get(0)), "fix.msg_type_name")).isEqualTo("Heartbeat");
    assertThat(JsonCheck.get(JsonCheck.object(lines.get(1)), "fix.direction")).isEqualTo("out");
  }

  @Test
  void recordingsExportToNdjson() throws Exception {
    ManualClock clock = new ManualClock(T0);
    ManyToOneRing ring = ManyToOneRing.allocate(256 * 1024);
    EventRecorder recorder = new EventRecorder(ring, clock, 4096);
    Path recordings = dir.resolve("rec");
    String wire = FixMessages.build("FIX.4.4", "35=D|49=C|56=B|34=12|52=20261201-10:00:00|11=O1|55=VOD.L");
    try (RecordingWriter writer = new RecordingWriter(new RecordingWriter.Config(recordings, "recording", 64 * 1024, 3, false), ring, clock)) {
      recorder.messageIn(1, 12, FixMessages.bytes(wire), 0, wire.length());
      recorder.reject(1, 13, 5, 54, "bad side");
      recorder.sessionState(1, 4, "LOGGED_ON");
      recorder.sequenceGap(1, 10, 15);
      recorder.mark(0, "open");
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    long n =
        new RecordingNdjsonExporter("turingfix", "rec", BundledDictionaries.load(Version.FIX44), Map.of(1, "FIX.4.4:C->B"))
            .export(recordings, "recording", out);
    assertThat(n).isEqualTo(5);
    List<String> lines = out.toString(StandardCharsets.UTF_8).lines().toList();
    assertThat(lines).hasSize(5);
    assertThat(JsonCheck.object(lines.get(0)).get("message")).isEqualTo("IN D NewOrderSingle 12 C->B");
    assertThat(JsonCheck.get(JsonCheck.object(lines.get(1)), "fix.reject.ref_tag")).isEqualTo(54L);
    assertThat(JsonCheck.object(lines.get(3)).get("message")).isEqualTo("sequence gap: expected 10, received 15");
    assertThat(JsonCheck.get(JsonCheck.object(lines.get(4)), "fix.session")).isEqualTo("0");
  }
}
