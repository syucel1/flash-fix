package io.turingfix.observability;

import io.turingfix.core.ring.ManyToOneRing;
import io.turingfix.core.time.CalibratedEpochClock;
import io.turingfix.core.time.EpochClock;
import io.turingfix.dictionary.DataDictionary;
import io.turingfix.observability.codec.CodecMetrics;
import io.turingfix.observability.logging.AsyncLogAppender;
import io.turingfix.observability.logging.EcsEventEncoder;
import io.turingfix.observability.logging.EcsMessageEncoder;
import io.turingfix.observability.logging.FixMessageLog;
import io.turingfix.observability.logging.RollingFileSink;
import io.turingfix.observability.metrics.JvmMetrics;
import io.turingfix.observability.metrics.Labels;
import io.turingfix.observability.metrics.MetricRegistry;
import io.turingfix.observability.prometheus.MetricsHttpServer;
import io.turingfix.observability.recording.EventRecorder;
import io.turingfix.observability.recording.RecordingMetrics;
import io.turingfix.observability.recording.RecordingWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything observability needs, built from {@link ObservabilitySettings} and closed in the
 * right order. The engine (M5) creates one of these at startup; sessions ask it for their
 * {@link CodecMetrics}, {@link FixMessageLog} and {@link EventRecorder}.
 *
 * <pre>{@code
 * try (Observability obs = Observability.start(ObservabilitySettings.from(settings), fix44)) {
 *   CodecMetrics metrics = obs.codecMetrics("FIX.4.4:CLIENT->BROKER");
 *   FixMessageLog log = obs.messageLog();
 *   ...
 * }
 * }</pre>
 */
public final class Observability implements AutoCloseable {

  private final ObservabilitySettings settings;
  private final DataDictionary dictionary;
  private final EpochClock clock = new CalibratedEpochClock();
  private final MetricRegistry registry;
  private MetricsHttpServer http;
  private AsyncLogAppender messageAppender;
  private ManyToOneRing recordingRing;
  private RecordingWriter recordingWriter;
  private final List<AutoCloseable> closeables = new ArrayList<>();

  private Observability(ObservabilitySettings settings, DataDictionary dictionary) {
    this.settings = settings;
    this.dictionary = dictionary;
    this.registry = new MetricRegistry("turingfix_", Labels.of("node", settings.nodeName()));
  }

  /**
   * @param dictionary names fields in the message log; may be null
   */
  public static Observability start(ObservabilitySettings settings, DataDictionary dictionary) throws IOException {
    Observability o = new Observability(settings, dictionary);
    try {
      o.init();
    } catch (IOException | RuntimeException e) {
      o.close();
      throw e;
    }
    return o;
  }

  private void init() throws IOException {
    if (settings.jvmMetrics()) {
      JvmMetrics.register(registry);
    }
    if (settings.messageLogFile() != null) {
      RollingFileSink sink = new RollingFileSink(settings.messageLogFile(), settings.messageLogMaxBytes(), settings.messageLogMaxFiles());
      messageAppender = new AsyncLogAppender(sink, 4 * 1024 * 1024).start();
      closeables.add(messageAppender);
      registry.counter("log_lines_total", "Lines queued for the message log", messageAppender::appended);
      registry.counter("log_dropped_total", "Log lines dropped because the log ring was full", messageAppender::dropped);
    }
    if (settings.recordingDirectory() != null) {
      recordingRing = ManyToOneRing.allocate(8 * 1024 * 1024);
      recordingWriter =
          new RecordingWriter(
                  new RecordingWriter.Config(settings.recordingDirectory(), "recording", settings.recordingSegmentSize(), settings.recordingMaxSegments(), false),
                  recordingRing,
                  clock)
              .start();
      closeables.add(recordingWriter);
      RecordingMetrics.register(registry, recordingWriter);
    }
    if (settings.metricsEnabled()) {
      http = MetricsHttpServer.start(registry, settings.metricsHost(), settings.metricsPort());
      closeables.add(http);
    }
  }

  public MetricRegistry registry() {
    return registry;
  }

  public EpochClock clock() {
    return clock;
  }

  /** Port the metrics endpoint listens on (useful with MetricsPort=0), or -1 when disabled. */
  public int metricsPort() {
    return http == null ? -1 : http.port();
  }

  public MetricsHttpServer http() {
    return http;
  }

  public CodecMetrics codecMetrics(String session) {
    return new CodecMetrics(registry, session);
  }

  /** A message log for one thread, or null if MessageLogFile isn't set. */
  public FixMessageLog messageLog() {
    if (messageAppender == null) {
      return null;
    }
    EcsMessageEncoder encoder =
        new EcsMessageEncoder(256 * 1024, settings.serviceName(), settings.nodeName(), dictionary, settings.messageLogFields(), settings.messageLogRaw());
    return new FixMessageLog(encoder, messageAppender, clock);
  }

  /** An event encoder writing to the same log, for session events; null if logging is off. */
  public EcsEventEncoder eventEncoder() {
    return messageAppender == null ? null : new EcsEventEncoder(64 * 1024, settings.serviceName(), settings.nodeName());
  }

  public AsyncLogAppender messageAppender() {
    return messageAppender;
  }

  /** A recorder for one thread, or null if RecordingDirectory isn't set. */
  public EventRecorder recorder(String name) {
    if (recordingRing == null) {
      return null;
    }
    EventRecorder r = new EventRecorder(recordingRing, clock, 64 * 1024);
    RecordingMetrics.register(registry, name, r);
    return r;
  }

  /** Stops the endpoint first, then flushes logs and recordings. */
  @Override
  public void close() throws IOException {
    IOException first = null;
    for (int i = closeables.size() - 1; i >= 0; i--) {
      try {
        closeables.get(i).close();
      } catch (Exception e) {
        if (first == null) {
          first = e instanceof IOException io ? io : new IOException(e);
        }
      }
    }
    closeables.clear();
    if (first != null) {
      throw first;
    }
  }
}
