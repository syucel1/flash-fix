package io.turingfix.observability.recording;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.ring.RecordHandler;
import io.turingfix.core.time.EpochClock;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;

/**
 * Consumer side of the flight recorder: drains the ring on its own thread and appends events to
 * segment files ({@code <prefix>-000001.tfxr}, ...) of a fixed size in one directory. When a
 * record doesn't fit, the segment is closed and the next one started; once there are more than
 * {@code maxSegments}, the oldest are deleted.
 *
 * <p>Records are batched in a direct buffer and written with positional writes, so a slow disk
 * shows up as ring back-pressure (dropped events, counted by the recorders), never as latency on
 * the trading threads.
 */
public final class RecordingWriter implements AutoCloseable {

  /** Recording settings. */
  public record Config(Path directory, String prefix, int segmentSize, int maxSegments, boolean forceOnRoll) {
    public Config {
      if (segmentSize < 64 * 1024 || segmentSize % 8 != 0) {
        throw new IllegalArgumentException("segment size must be >= 64 KiB and a multiple of 8");
      }
      if (maxSegments < 1) {
        throw new IllegalArgumentException("keep at least one segment");
      }
    }

    public static Config defaults(Path directory) {
      return new Config(directory, "recording", 64 * 1024 * 1024, 32, false);
    }
  }

  private final Config config;
  private final ManyToOneRing ring;
  private final EpochClock clock;
  private final Bytes batch = Bytes.allocateDirect(256 * 1024);
  private final RecordHandler handler = this::onRecord;
  private final AtomicLong bytesWritten = new AtomicLong();
  private final AtomicLong eventsWritten = new AtomicLong();
  private final AtomicLong segmentsCreated = new AtomicLong();
  private final AtomicLong oversize = new AtomicLong();

  private FileChannel channel;
  private long segment;
  private int filePosition; // where the batch will land in the current segment
  private int batchLength;
  private IOException failure;

  private volatile boolean running;
  private Thread thread;

  public RecordingWriter(Config config, ManyToOneRing ring, EpochClock clock) throws IOException {
    this.config = config;
    this.ring = ring;
    this.clock = clock;
    Files.createDirectories(config.directory());
    this.segment = lastSegmentIndex(); // continue after any existing files
    openNextSegment();
  }

  /** Starts the background drain thread. */
  public synchronized RecordingWriter start() {
    if (thread == null) {
      running = true;
      thread = new Thread(this::run, "turingfix-recorder");
      thread.setDaemon(true);
      thread.start();
    }
    return this;
  }

  private void run() {
    long idle = 0;
    while (running) {
      int n = drain(1024);
      if (n == 0) {
        LockSupport.parkNanos(idle < 100 ? 1_000 : 100_000);
        idle++;
      } else {
        idle = 0;
      }
    }
  }

  /**
   * Moves up to {@code limit} events from the ring to disk. Returns how many. Called by the
   * writer thread, or directly by tests and single-threaded tools.
   */
  public int drain(int limit) {
    int n = ring.read(handler, limit);
    flushBatch();
    if (failure != null) {
      IOException f = failure;
      failure = null;
      throw new UncheckedIOException("recording failed", f);
    }
    return n;
  }

  private void onRecord(int type, Bytes src, int offset, int length) {
    if (failure != null) {
      return;
    }
    int total = RecordingFormat.align(RecordingFormat.RECORD_HEADER + length);
    if (total > config.segmentSize() - RecordingFormat.FILE_HEADER || total > batch.capacity()) {
      oversize.incrementAndGet(); // can never fit; rolling over wouldn't help
      return;
    }
    try {
      if (filePosition + batchLength + total > config.segmentSize()) {
        flushBatch();
        openNextSegment();
      }
      if (batchLength + total > batch.capacity()) {
        flushBatch();
      }
      int at = batchLength;
      batch.putIntLE(at, length);
      batch.putShortLE(at + 4, (short) type);
      batch.putShortLE(at + 6, (short) 0);
      batch.putBytes(at + RecordingFormat.RECORD_HEADER, src, offset, length);
      int pad = total - RecordingFormat.RECORD_HEADER - length;
      if (pad > 0) {
        batch.setMemory(at + RecordingFormat.RECORD_HEADER + length, pad, (byte) 0);
      }
      batchLength += total;
      eventsWritten.incrementAndGet();
    } catch (IOException e) {
      failure = e;
    }
  }

  private void flushBatch() {
    if (batchLength == 0 || channel == null) {
      return;
    }
    try {
      ByteBuffer bb = batch.byteBuffer().duplicate();
      bb.position(0).limit(batchLength);
      long pos = filePosition;
      while (bb.hasRemaining()) {
        pos += channel.write(bb, pos);
      }
      filePosition += batchLength;
      bytesWritten.addAndGet(batchLength);
      batchLength = 0;
    } catch (IOException e) {
      failure = e;
      batchLength = 0;
    }
  }

  private void openNextSegment() throws IOException {
    closeSegment();
    segment++;
    Path file = config.directory().resolve(RecordingFormat.fileName(config.prefix(), segment));
    try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
      raf.setLength(config.segmentSize()); // zero-filled: a zero length marks the end
    }
    channel = FileChannel.open(file, java.nio.file.StandardOpenOption.WRITE);
    ByteBuffer header = ByteBuffer.allocate(RecordingFormat.FILE_HEADER).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    header.putInt(RecordingFormat.H_MAGIC, RecordingFormat.MAGIC);
    header.putShort(RecordingFormat.H_VERSION, (short) RecordingFormat.VERSION);
    header.putInt(RecordingFormat.H_SEGMENT, (int) segment);
    header.putLong(RecordingFormat.H_CREATED, clock.epochNanos());
    header.putInt(RecordingFormat.H_SIZE, config.segmentSize());
    channel.write(header, 0);
    filePosition = RecordingFormat.FILE_HEADER;
    segmentsCreated.incrementAndGet();
    pruneOldSegments();
  }

  private void closeSegment() throws IOException {
    if (channel != null) {
      if (config.forceOnRoll()) {
        channel.force(false);
      }
      channel.close();
      channel = null;
    }
  }

  private void pruneOldSegments() throws IOException {
    List<Path> files = segments(config.directory(), config.prefix());
    for (int i = 0; i < files.size() - config.maxSegments(); i++) {
      Files.deleteIfExists(files.get(i));
    }
  }

  private long lastSegmentIndex() throws IOException {
    List<Path> files = segments(config.directory(), config.prefix());
    if (files.isEmpty()) {
      return 0;
    }
    return segmentIndex(files.get(files.size() - 1));
  }

  /** Segment files of a recording, oldest first. */
  public static List<Path> segments(Path directory, String prefix) throws IOException {
    List<Path> out = new ArrayList<>();
    if (!Files.isDirectory(directory)) {
      return out;
    }
    try (Stream<Path> s = Files.list(directory)) {
      s.filter(p -> {
            String n = p.getFileName().toString();
            return n.startsWith(prefix + "-") && n.endsWith(RecordingFormat.SUFFIX);
          })
          .forEach(out::add);
    }
    out.sort((x, y) -> Long.compare(segmentIndex(x), segmentIndex(y)));
    return out;
  }

  static long segmentIndex(Path file) {
    String n = file.getFileName().toString();
    String digits = n.substring(n.lastIndexOf('-') + 1, n.length() - RecordingFormat.SUFFIX.length());
    try {
      return Long.parseLong(digits);
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  public long bytesWritten() {
    return bytesWritten.get();
  }

  public long eventsWritten() {
    return eventsWritten.get();
  }

  public long segmentsCreated() {
    return segmentsCreated.get();
  }

  /** Events skipped because a single event was bigger than a segment. */
  public long oversizeSkipped() {
    return oversize.get();
  }

  /** Stops the thread, writes what's left in the ring, closes the file. */
  @Override
  public synchronized void close() throws IOException {
    running = false;
    if (thread != null) {
      try {
        thread.join(5_000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      thread = null;
    }
    while (ring.read(handler, 1024) > 0) {
      // drain
    }
    flushBatch();
    closeSegment();
    if (failure != null) {
      throw failure;
    }
  }
}
