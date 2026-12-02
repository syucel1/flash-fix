package io.turingfix.core.bench;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.AsciiLongs;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.ring.OneToOneRing;
import io.turingfix.core.ring.RecordHandler;
import io.turingfix.core.time.TimestampFormatter;
import io.turingfix.core.time.TimestampPrecision;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Thread)
public class CoreBenchmarks {

  private final Bytes text =
      Bytes.wrap("34=123456789\u000144=1234.5678\u0001".getBytes(StandardCharsets.US_ASCII));
  private final Bytes out = Bytes.allocateDirect(64);
  private final Decimal price = new Decimal();
  private final TimestampFormatter timestamps = new TimestampFormatter();
  private final OneToOneRing spsc = OneToOneRing.allocate(64 * 1024);
  private final ManyToOneRing mpsc = ManyToOneRing.allocate(64 * 1024);
  private final RecordHandler sink = (t, b, o, l) -> {};
  private long now;

  @Setup
  public void setUp() {
    now = System.currentTimeMillis() * 1_000_000L;
  }

  @Benchmark
  public long parseSeqNum() {
    return AsciiLongs.parse(text, 3, 9);
  }

  @Benchmark
  public int parseAndFormatPrice() {
    price.parse(text, 16, 9);
    return price.format(out, 0);
  }

  @Benchmark
  public int formatTimestampMicros() {
    now += 1_234;
    return timestamps.format(out, 0, now, TimestampPrecision.MICROS);
  }

  @Benchmark
  public int spscWriteRead() {
    spsc.write(1, text, 0, 24);
    return spsc.read(sink, 1);
  }

  @Benchmark
  public int mpscWriteRead() {
    mpsc.write(1, text, 0, 24);
    return mpsc.read(sink, 1);
  }
}
