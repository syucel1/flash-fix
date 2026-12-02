package io.turingfix.observability.logging;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * An append-only log file with logrotate-style rolling: when the active file would grow past
 * {@code maxBytes} it is renamed to {@code name.1.ndjson} (shifting {@code .1} to {@code .2} and
 * so on, dropping the oldest beyond {@code maxFiles}) and a fresh file is started. Filebeat's
 * {@code filestream} input follows these renames by file identity, so nothing is read twice.
 *
 * <p>Used only by {@link AsyncLogAppender}'s background thread.
 */
public final class RollingFileSink implements AutoCloseable {

  private final Path active;
  private final String base;
  private final String extension;
  private final long maxBytes;
  private final int maxFiles;
  private FileChannel channel;
  private long size;
  private long rotations;

  /**
   * @param file the active file, e.g. {@code logs/turingfix-messages.ndjson}
   * @param maxFiles rolled files to keep besides the active one
   */
  public RollingFileSink(Path file, long maxBytes, int maxFiles) throws IOException {
    if (maxBytes < 1024 || maxFiles < 1) {
      throw new IllegalArgumentException("maxBytes >= 1024 and maxFiles >= 1");
    }
    this.active = file;
    String name = file.getFileName().toString();
    int dot = name.lastIndexOf('.');
    this.base = dot > 0 ? name.substring(0, dot) : name;
    this.extension = dot > 0 ? name.substring(dot) : "";
    this.maxBytes = maxBytes;
    this.maxFiles = maxFiles;
    Path dir = file.toAbsolutePath().getParent();
    if (dir != null) {
      Files.createDirectories(dir);
    }
    open();
  }

  private void open() throws IOException {
    channel = FileChannel.open(active, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
    size = channel.size();
  }

  /** Path of rolled file {@code n} (1 = newest). */
  public Path rolled(int n) {
    return active.resolveSibling(base + "." + n + extension);
  }

  /** Writes the buffer's remaining bytes, rolling first if they wouldn't fit. */
  public void write(ByteBuffer data) throws IOException {
    int n = data.remaining();
    if (size > 0 && size + n > maxBytes) {
      roll();
    }
    while (data.hasRemaining()) {
      size += channel.write(data);
    }
  }

  public void roll() throws IOException {
    channel.close();
    Files.deleteIfExists(rolled(maxFiles));
    for (int i = maxFiles - 1; i >= 1; i--) {
      Path from = rolled(i);
      if (Files.exists(from)) {
        Files.move(from, rolled(i + 1), StandardCopyOption.REPLACE_EXISTING);
      }
    }
    Files.move(active, rolled(1), StandardCopyOption.REPLACE_EXISTING);
    rotations++;
    open();
  }

  public void flush(boolean toDisk) throws IOException {
    if (toDisk) {
      channel.force(false);
    }
  }

  public long size() {
    return size;
  }

  public long rotations() {
    return rotations;
  }

  @Override
  public void close() throws IOException {
    channel.close();
  }
}
