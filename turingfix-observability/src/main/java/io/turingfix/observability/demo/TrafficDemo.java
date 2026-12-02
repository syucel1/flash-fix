package io.turingfix.observability.demo;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.number.Decimal;
import io.turingfix.core.time.SystemNanoClock;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.DataDictionary;
import io.turingfix.dictionary.Version;
import io.turingfix.dictionary.runtime.CompiledDictionary;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.dictionary.runtime.ValidationSettings;
import io.turingfix.dictionary.runtime.Validator;
import io.turingfix.observability.Observability;
import io.turingfix.observability.ObservabilitySettings;
import io.turingfix.observability.codec.CodecMetrics;
import io.turingfix.observability.codec.InboundListener;
import io.turingfix.observability.codec.MeteredInbound;
import io.turingfix.observability.logging.EcsEventEncoder;
import io.turingfix.observability.logging.FixMessageLog;
import io.turingfix.observability.metrics.Gauge;
import io.turingfix.observability.recording.EventRecorder;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.Framer;
import io.turingfix.tagvalue.MessageWriter;
import io.turingfix.tagvalue.SwarTokenizer;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.locks.LockSupport;

/**
 * Feeds realistic traffic through the real codec, metrics, log and recorder so the shipped
 * Grafana and Kibana dashboards have something to show before the session layer exists.
 *
 * <p>Three simulated sessions send NewOrderSingles and get ExecutionReports back, with the
 * occasional mistake mixed in: a bad Side, a missing tag, line noise, a sequence gap.
 *
 * <pre>
 * ./gradlew :turingfix-observability:runDemo
 * # or: java ... TrafficDemo MetricsPort=9464 MessageLogFile=logs/turingfix-messages.ndjson Rate=2000
 * </pre>
 *
 * Settings are {@code Key=Value} arguments ({@link ObservabilitySettings} keys plus {@code Rate},
 * messages per second, and {@code Seconds}, 0 for "until stopped").
 */
public final class TrafficDemo {

  private static final String[] SESSIONS = {"FIX.4.4:CLIENT1->BROKER", "FIX.4.4:CLIENT2->BROKER", "FIX.4.4:ALGO->BROKER"};
  private static final String[] SYMBOLS = {"VOD.L", "BP.L", "HSBA.L", "AZN.L", "ULVR.L", "GSK.L"};

  private final SplittableRandom random = new SplittableRandom(42);
  private final Observability obs;
  private final DataDictionary dictionary;
  private final Session[] sessions;
  private final MessageWriter writer = new MessageWriter();
  private final Bytes out = Bytes.allocateDirect(64 * 1024);
  private final MessageWriter erWriter = new MessageWriter();
  private final Bytes erBuffer = Bytes.allocateDirect(4096);
  private final Decimal price = new Decimal();
  private final Decimal qty = new Decimal();
  private long sent;

  private final class Session {
    final int id;
    final String name;
    final CodecMetrics metrics;
    final MeteredInbound inbound;
    final Gauge seqIn;
    final Gauge seqOut;
    final InboundListener listener;
    int nextIn = 1;
    int nextOut = 1;

    Session(int id, String name) {
      this.id = id;
      this.name = name;
      this.metrics = obs.codecMetrics(name);
      CompiledDictionary compiled = CompiledDictionary.compile(dictionary);
      this.inbound =
          new MeteredInbound(
              new Framer(64 * 1024, true),
              new SwarTokenizer(DataFieldTags.defaults()),
              new Validator(compiled, ValidationSettings.DEFAULTS),
              metrics,
              SystemNanoClock.INSTANCE,
              512,
              10_000);
      this.seqIn = obs.registry().gauge("session_next_seq_num", "Next expected / next outgoing MsgSeqNum", "session", name, "direction", "in");
      this.seqOut = obs.registry().gauge("session_next_seq_num", "Next expected / next outgoing MsgSeqNum", "session", name, "direction", "out");
      obs.registry().gauge("session_logged_on", "1 when the session is logged on", () -> 1, "session", name);
      this.listener = listener(this);
    }
  }

  private final FixMessageLog log;
  private final EcsEventEncoder events;
  private final EventRecorder recorder;

  private TrafficDemo(Observability obs, DataDictionary dictionary) {
    this.obs = obs;
    this.dictionary = dictionary;
    this.log = obs.messageLog();
    this.events = obs.eventEncoder();
    this.recorder = obs.recorder("demo");
    this.sessions = new Session[SESSIONS.length];
    for (int i = 0; i < SESSIONS.length; i++) {
      sessions[i] = new Session(i + 1, SESSIONS[i]);
      event(sessions[i], "logged_on");
    }
  }

  public static void main(String[] args) throws Exception {
    Map<String, String> settings = new HashMap<>();
    settings.put("MessageLogFile", "logs/turingfix-messages.ndjson");
    settings.put("RecordingDirectory", "recordings");
    settings.put("RecordingSegmentSize", "16m");
    settings.put("NodeName", "demo-engine");
    for (String a : args) {
      String[] kv = a.split("=", 2);
      if (kv.length != 2) {
        throw new IllegalArgumentException("arguments are Key=Value, got " + a);
      }
      settings.put(kv[0], kv[1]);
    }
    int rate = Integer.parseInt(settings.getOrDefault("Rate", "500"));
    long seconds = Long.parseLong(settings.getOrDefault("Seconds", "0"));
    DataDictionary fix44 = BundledDictionaries.load(Version.FIX44);
    try (Observability obs = Observability.start(ObservabilitySettings.from(settings), fix44)) {
      System.out.printf("metrics on http://localhost:%d/metrics, %d msg/s, logs to %s%n", obs.metricsPort(), rate, settings.get("MessageLogFile"));
      new TrafficDemo(obs, fix44).run(rate, seconds);
    }
  }

  /** Runs at roughly {@code rate} orders per second for {@code seconds} (0 = forever). */
  public long run(int rate, long seconds) {
    long interval = 1_000_000_000L / Math.max(1, rate);
    long start = System.nanoTime();
    long end = seconds <= 0 ? Long.MAX_VALUE : start + seconds * 1_000_000_000L;
    long next = start;
    long lastReport = start;
    while (System.nanoTime() < end) {
      step();
      next += interval;
      long now = System.nanoTime();
      if (next > now) {
        LockSupport.parkNanos(next - now);
      }
      if (now - lastReport > 10_000_000_000L) {
        lastReport = now;
        System.out.printf("sent %d orders%n", sent);
      }
    }
    return sent;
  }

  /** One order and its execution report, sometimes with a problem. */
  public void step() {
    Session s = sessions[random.nextInt(sessions.length)];
    int roll = random.nextInt(1000);
    if (roll < 3) {
      // line noise on the wire
      Bytes noise = Bytes.wrap("@@garbage@@\u0001".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
      s.inbound.process(noise, 0, noise.capacity(), s.listener);
      return;
    }
    if (roll < 5) {
      s.nextIn += 1 + random.nextInt(3); // gap
      gap(s);
    }
    int len = order(s, roll < 15 ? 'Q' : random.nextBoolean() ? '1' : '2', roll >= 15 && roll < 20);
    s.inbound.process(out, writer.messageOffset(), len, s.listener);
  }

  private InboundListener listener(Session s) {
    return new InboundListener() {
      @Override
      public void onMessage(Bytes b, int offset, int length, FieldIndex f, MessageStructure st) {
        s.nextIn++;
        s.seqIn.set(s.nextIn);
        if (log != null) {
          log.inbound(s.name, b, offset, length);
        }
        if (recorder != null) {
          recorder.messageIn(s.id, s.nextIn - 1, b, offset, length);
        }
        executionReport(s);
      }

      @Override
      public void onInvalid(Bytes b, int offset, int length, FieldIndex f, MessageStructure st, ValidationResult r) {
        s.nextIn++;
        if (log != null) {
          log.inbound(s.name, b, offset, length);
          if (events != null) {
            int n = events.reject(System.currentTimeMillis() * 1_000_000L, s.name, s.nextIn - 1, r.reason(), r.refTag(), r.describe());
            obs.messageAppender().append(events.buffer(), 0, n);
          }
        }
        if (recorder != null) {
          recorder.reject(s.id, s.nextIn - 1, r.reason(), r.refTag(), r.describe());
        }
      }

      @Override
      public void onDropped(Bytes b, int offset, int length, int status) {
        if (recorder != null) {
          recorder.garbled(s.id, b, offset, length);
        }
      }
    };
  }

  private int order(Session s, char side, boolean dropOrdType) {
    price.set(1000 + random.nextInt(9000), 2);
    qty.set(100L * (1 + random.nextInt(50)), 0);
    long now = System.currentTimeMillis() * 1_000_000L;
    writer.begin(out, 0, "FIX.4.4", "D")
        .putAscii(49, "CLIENT")
        .putAscii(56, "BROKER")
        .putLong(34, s.nextIn)
        .putUtcTimestamp(52, now, TimestampPrecision.MILLIS)
        .putAscii(11, "ORD-" + s.id + "-" + s.nextIn)
        .putChar(21, '1')
        .putAscii(55, SYMBOLS[random.nextInt(SYMBOLS.length)])
        .putChar(54, side)
        .putUtcTimestamp(60, now, TimestampPrecision.MILLIS)
        .putDecimal(38, qty);
    if (!dropOrdType) {
      writer.putChar(40, '2');
    }
    writer.putDecimal(44, price);
    sent++;
    return writer.finish();
  }

  private void executionReport(Session s) {
    long now = System.currentTimeMillis() * 1_000_000L;
    Bytes er = erBuffer;
    MessageWriter w = erWriter;
    w.begin(er, 0, "FIX.4.4", "8")
        .putAscii(49, "BROKER")
        .putAscii(56, "CLIENT")
        .putLong(34, s.nextOut)
        .putUtcTimestamp(52, now, TimestampPrecision.MILLIS)
        .putAscii(37, "X" + s.nextOut)
        .putAscii(17, "E" + s.nextOut)
        .putChar(150, '0')
        .putChar(39, '0')
        .putAscii(55, "VOD.L")
        .putChar(54, '1')
        .putLong(151, 100)
        .putLong(14, 0)
        .putLong(6, 0);
    int len = w.finish();
    s.metrics.onSent(len);
    s.nextOut++;
    s.seqOut.set(s.nextOut);
    if (log != null) {
      log.outbound(s.name, er, w.messageOffset(), len);
    }
    if (recorder != null) {
      recorder.messageOut(s.id, s.nextOut - 1, er, w.messageOffset(), len);
    }
  }

  private void gap(Session s) {
    if (recorder != null) {
      recorder.sequenceGap(s.id, s.nextIn - 2, s.nextIn);
    }
    if (events != null) {
      int n = events.sequenceGap(System.currentTimeMillis() * 1_000_000L, s.name, s.nextIn - 2, s.nextIn);
      obs.messageAppender().append(events.buffer(), 0, n);
    }
  }

  private void event(Session s, String state) {
    if (recorder != null) {
      recorder.sessionState(s.id, 4, state);
    }
    if (events != null) {
      int n = events.sessionState(System.currentTimeMillis() * 1_000_000L, s.name, state, "session " + s.name + " " + state);
      obs.messageAppender().append(events.buffer(), 0, n);
    }
  }

  public long sent() {
    return sent;
  }

  /** For tests: a demo wired to an existing Observability. */
  public static TrafficDemo create(Observability obs, DataDictionary dictionary) {
    return new TrafficDemo(obs, dictionary);
  }
}
