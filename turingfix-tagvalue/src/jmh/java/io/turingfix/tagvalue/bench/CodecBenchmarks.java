package io.turingfix.tagvalue.bench;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.tagvalue.Checksum;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.Framer;
import io.turingfix.tagvalue.MessageView;
import io.turingfix.tagvalue.MessageWriter;
import io.turingfix.tagvalue.ResendStamper;
import io.turingfix.tagvalue.SimpleTokenizer;
import io.turingfix.tagvalue.SwarTokenizer;
import io.turingfix.tagvalue.Tags;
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

/** Decode/encode cost of a typical ExecutionReport. Run with {@code ./gradlew :turingfix-tagvalue:jmh}. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
@State(Scope.Thread)
public class CodecBenchmarks {

  private static final String EXEC_REPORT =
      "35=8\u000134=4711\u000149=BROKER\u000156=CLIENT\u000152=20261201-10:00:00.123\u0001"
          + "37=O-1\u000111=C-1\u000117=E-1\u0001150=F\u000139=2\u000155=VOD.L\u000154=1\u0001"
          + "38=100\u000132=100\u000131=72.15\u0001151=0\u000114=100\u00016=72.15\u0001"
          + "60=20261201-10:00:00.120\u0001";

  private final Bytes wire = Bytes.allocateDirect(1024);
  private final Bytes out = Bytes.allocateDirect(1024);
  private final FieldIndex fields = new FieldIndex(64);
  private final MessageView view = new MessageView(64);
  private final MessageWriter writer = new MessageWriter();
  private final Framer framer = new Framer(4096, true);
  private final SwarTokenizer swar = new SwarTokenizer(DataFieldTags.defaults());
  private final SimpleTokenizer simple = new SimpleTokenizer(DataFieldTags.defaults());
  private final ResendStamper stamper = new ResendStamper(TimestampPrecision.MILLIS);
  private final Decimal px = new Decimal(7215, 2);
  private final Decimal scratch = new Decimal();
  private int length;
  private long now;

  @Setup
  public void setUp() {
    String body = EXEC_REPORT;
    String head = "8=FIX.4.4\u00019=" + body.length() + "\u0001";
    byte[] noTrailer = (head + body).getBytes(StandardCharsets.US_ASCII);
    int sum = Checksum.sumOf(noTrailer);
    byte[] all = (head + body + String.format("10=%03d\u0001", sum & 0xFF)).getBytes(StandardCharsets.US_ASCII);
    wire.putBytes(0, all);
    length = all.length;
    now = System.currentTimeMillis() * 1_000_000L;
  }

  @Benchmark
  public int frame() {
    return framer.frame(wire, 0, length);
  }

  @Benchmark
  public int tokenizeSwar() {
    return swar.tokenize(wire, 0, length, fields);
  }

  @Benchmark
  public int tokenizeSimple() {
    return simple.tokenize(wire, 0, length, fields);
  }

  @Benchmark
  public long decodeAndRead() {
    swar.tokenize(wire, 0, length, fields);
    view.wrap(wire, 0, length, fields);
    view.decimal(31, scratch);
    return view.seqNum() + view.longValue(14) + scratch.mantissa();
  }

  @Benchmark
  public int encode() {
    return writer
        .begin(out, 0, "FIX.4.4", "D")
        .putAscii(Tags.SENDER_COMP_ID, "CLIENT")
        .putAscii(Tags.TARGET_COMP_ID, "BROKER")
        .putLong(Tags.MSG_SEQ_NUM, 4712)
        .putUtcTimestamp(Tags.SENDING_TIME, now, TimestampPrecision.MILLIS)
        .putAscii(11, "C-2")
        .putAscii(55, "VOD.L")
        .putChar(54, '1')
        .putLong(38, 100)
        .putChar(40, '2')
        .putDecimal(44, px)
        .finish();
  }

  @Benchmark
  public int restamp() {
    swar.tokenize(wire, 0, length, fields);
    return stamper.restamp(wire, 0, length, fields, now, out, 0);
  }
}
