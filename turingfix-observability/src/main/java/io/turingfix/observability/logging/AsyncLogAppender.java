package io.turingfix.observability.logging;

import io.turingfix.core.HotPath;
import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.ring.RecordHandler;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * Hands finished log lines to a background thread through a ring, so the caller never waits for
 * the disk. Lines are batched into one write per drain. If the ring is full the line is dropped
 * and counted - a log that blocks trading is worse than a log with a hole in it.
 */
public final class AsyncLogAppender implements AutoCloseable {

  private final ManyToOneRing ring;
  private final RollingFileSink sink;
  private final Bytes batch;
  private final ByteBuffer batchView;
  private final RecordHandler handler = this::onLine;
  private final AtomicLong appended = new AtomicLong();
  private final AtomicLong dropped = new AtomicLong();
  private final AtomicLong written = new AtomicLong();
  private int batchLength;
  private IOException failure;
  private volatile boolean running;
  private Thread thread;

  public AsyncLogAppender(RollingFileSink sink, int ringCapacity) {
    this.sink = sink;
    this.ring = ManyToOneRing.allocate(ringCapacity);
    this.batch = Bytes.allocateDirect(Math.max(64 * 1024, ring.maxPayloadLength() * 2));
    this.batchView = batch.byteBuffer().duplicate();
  }

  /** Queues one line (already ending in '\n'). Never blocks; false if it had to be dropped. */
  @HotPath
  public boolean append(Bytes line, int offset, int length) {
    if (length > ring.maxPayloadLength() || !ring.write(1, line, offset, length)) {
      dropped.incrementAndGet();
      return false;
    }
    appended.incrementAndGet();
    return true;
  }

  public synchronized AsyncLogAppender start() {
    if (thread == null) {
      running = true;
      thread = new Thread(this::run, "turingfix-log-appender");
      thread.setDaemon(true);
      thread.start();
    }
    return this;
  }

  private void run() {
    while (running) {
      if (drain() == 0) {
        LockSupport.parkNanos(200_000);
      }
    }
  }

  /** Writes whatever is queued; returns the number of lines. */
  public int drain() {
    int n = ring.read(handler, 4096);
    flush();
    if (failure != null) {
      IOException f = failure;
      failure = null;
      throw new UncheckedIOException("log write failed", f);
    }
    return n;
  }

  private void onLine(int type, Bytes src, int offset, int length) {
    if (batchLength + length > batch.capacity()) {
      flush();
    }
    batch.putBytes(batchLength, src, offset, length);
    batchLength += length;
    written.incrementAndGet();
  }

  private void flush() {
    if (batchLength == 0) {
      return;
    }
    try {
      batchView.clear().limit(batchLength);
      sink.write(batchView);
    } catch (IOException e) {
      failure = e;
    }
    batchLength = 0;
  }

  public long appended() {
    return appended.get();
  }

  public long dropped() {
    return dropped.get();
  }

  public long written() {
    return written.get();
  }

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
    while (ring.read(handler, 4096) > 0) {
      // drain
    }
    flush();
    sink.close();
    if (failure != null) {
      throw failure;
    }
  }
}
