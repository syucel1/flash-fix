package io.turingfix.observability.recording;

import io.turingfix.core.buffer.Bytes;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Reads recordings back, oldest segment first. Works on a recording that is still being written
 * (it stops at the first zero length), and on files left behind by a crash.
 *
 * <pre>{@code
 * RecordingReader.read(dir, "recording", e -> {
 *   if (e.type() == EventType.MESSAGE_IN) { ... }
 *   return true; // false stops
 * });
 * }</pre>
 */
public final class RecordingReader {

  /** Return false to stop reading. */
  @FunctionalInterface
  public interface EventHandler {
    boolean onEvent(RecordedEvent event);
  }

  private RecordingReader() {}

  /** Reads every segment in the directory; returns the number of events delivered. */
  public static long read(Path directory, String prefix, EventHandler handler) throws IOException {
    long n = 0;
    RecordedEvent event = new RecordedEvent();
    for (Path file : RecordingWriter.segments(directory, prefix)) {
      long r = readSegment(file, event, handler);
      if (r < 0) {
        return n - r - 1;
      }
      n += r;
    }
    return n;
  }

  /** Reads one file. Returns events read, or {@code -(events + 1)} if the handler stopped early. */
  public static long readSegment(Path file, EventHandler handler) throws IOException {
    return readSegment(file, new RecordedEvent(), handler);
  }

  private static long readSegment(Path file, RecordedEvent event, EventHandler handler) throws IOException {
    ByteBuffer content;
    try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
      long size = ch.size();
      if (size < RecordingFormat.FILE_HEADER || size > Integer.MAX_VALUE) {
        throw new IOException(file + ": not a recording segment (size " + size + ")");
      }
      content = ByteBuffer.allocateDirect((int) size).order(ByteOrder.LITTLE_ENDIAN);
      while (content.hasRemaining() && ch.read(content) >= 0) {
        // read it all
      }
    }
    Bytes b = Bytes.wrap(content);
    if (b.getIntLE(RecordingFormat.H_MAGIC) != RecordingFormat.MAGIC) {
      throw new IOException(file + ": bad magic, not a .tfxr file");
    }
    int version = b.getShortLE(RecordingFormat.H_VERSION);
    if (version != RecordingFormat.VERSION) {
      throw new IOException(file + ": unsupported recording version " + version);
    }
    long segment = b.getIntLE(RecordingFormat.H_SEGMENT) & 0xFFFF_FFFFL;
    int end = b.capacity();

    long n = 0;
    int pos = RecordingFormat.FILE_HEADER;
    while (pos + RecordingFormat.RECORD_HEADER <= end) {
      int length = b.getIntLE(pos);
      if (length == 0) {
        break; // end of written data
      }
      int total = RecordingFormat.align(RecordingFormat.RECORD_HEADER + length);
      if (length < EventLayout.HEADER || pos + total >= end) {
        break; // torn record at the end of a crashed segment
      }
      int type = b.getShortLE(pos + 4) & 0xFFFF;
      event.wrap(b, pos + RecordingFormat.RECORD_HEADER, type, segment);
      n++;
      if (!handler.onEvent(event)) {
        return -n - 1;
      }
      pos += total;
    }
    return n;
  }

  /** Convenience for tests and small tools: every event's type, session and payload as text. */
  public static List<String> summarize(Path directory, String prefix) throws IOException {
    List<String> out = new java.util.ArrayList<>();
    read(directory, prefix, e -> out.add((e.type() == null ? "?" + e.typeCode() : e.type().shortName()) + " " + e.session() + " " + e.payloadText()));
    return out;
  }
}
