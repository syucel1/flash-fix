package io.turingfix.observability.bench;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.time.ManualClock;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.observability.logging.EcsMessageEncoder;
import io.turingfix.observability.metrics.Counter;
import io.turingfix.observability.metrics.Histogram;
import io.turingfix.observability.metrics.Labels;
import io.turingfix.observability.metrics.MetricRegistry;
import io.turingfix.observability.prometheus.PrometheusTextFormat;
import io.turingfix.observability.recording.EventRecorder;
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

/**
 * What observability costs the hot path. Everything except the scrape should be 0 B/op; the
 * counter and histogram should be a few ns, the recorder well under a microsecond.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Thread)
public class ObservabilityBenchmarks {

  private static final String ORDER =
      "8=FIX.4.4\u00019=148\u000135=D\u000149=CLIENT\u000156=BROKER\u000134=4711\u000152=20261201-10:00:00.123\u0001"
          + "11=ORD-1\u000121=1\u000155=VOD.L\u000154=1\u000160=20261201-10:00:00.120\u000138=100\u000140=2\u000144=72.15\u000110=000\u0001";

  private final MetricRegistry registry = new MetricRegistry("turingfix_", Labels.NONE);
  private final Counter counter = registry.counter("bench_total", "bench");
  private final Histogram histogram = registry.latency("bench_latency_seconds", "bench");
  private final ManualClock clock = new ManualClock(1_796_119_200_000_000_000L);
  private final ManyToOneRing ring = ManyToOneRing.allocate(1 << 22);
  private final EventRecorder recorder = new EventRecorder(ring, clock, 4096);
  private final Bytes order = Bytes.allocateDirect(512);
  private EcsMessageEncoder encoder;
  private long value = 1;

  @Setup
  public void setUp() {
    byte[] raw = ORDER.getBytes(StandardCharsets.US_ASCII);
    order.putBytes(0, raw);
    encoder = new EcsMessageEncoder(64 * 1024, "turingfix", "bench", BundledDictionaries.load(Version.FIX44), true, true);
    for (int i = 0; i < 20; i++) {
      registry.counter("series_total", "bench", "i", Integer.toString(i)).add(i);
      registry.latency("series_latency_seconds", "bench", "i", Integer.toString(i)).record(i * 1000L);
    }
  }

  @Benchmark
  public void counterIncrement() {
    counter.inc();
  }

  @Benchmark
  public void histogramRecord() {
    value = value * 6364136223846793005L + 1442695040888963407L;
    histogram.record((value >>> 40) & 0xFFFFF);
  }

  @Benchmark
  public int ecsEncodeOrder() {
    return encoder.encode(clock.epochNanos(), true, "FIX.4.4:CLIENT->BROKER", order, 0, ORDER.length());
  }

  @Benchmark
  public int recordAndDrain() {
    recorder.messageIn(1, 4711, order, 0, ORDER.length());
    return ring.read((type, buf, off, len) -> {}, 16);
  }

  @Benchmark
  public int prometheusScrape() {
    return PrometheusTextFormat.write(registry).length();
  }
}
