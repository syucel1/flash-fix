package io.turingfix.observability.logging;

import io.turingfix.dictionary.DataDictionary;
import io.turingfix.observability.recording.EventType;
import io.turingfix.observability.recording.RecordedEvent;
import io.turingfix.observability.recording.RecordingReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * Converts a binary recording into ECS NDJSON - the same documents the live log produces - so a
 * past session can be loaded into Elasticsearch for investigation:
 *
 * <pre>
 * RecordingTool recordings/ --ndjson --dictionary FIX44 &gt; session.ndjson
 * curl -s -H 'Content-Type: application/x-ndjson' --data-binary @bulk.ndjson localhost:9200/_bulk
 * </pre>
 *
 * (or let Filebeat pick the file up from its watched directory).
 */
public final class RecordingNdjsonExporter {

  private final EcsMessageEncoder messages;
  private final EcsEventEncoder events;
  private final Map<Integer, String> sessionNames;

  public RecordingNdjsonExporter(String serviceName, String nodeName, DataDictionary dictionary, Map<Integer, String> sessionNames) {
    this.messages = new EcsMessageEncoder(1 << 20, serviceName, nodeName, dictionary, true, true);
    this.events = new EcsEventEncoder(64 * 1024, serviceName, nodeName);
    this.sessionNames = sessionNames;
  }

  /** Writes one line per event; returns the number written. */
  public long export(Path directory, String prefix, OutputStream out) throws IOException {
    long[] n = {0};
    try {
      RecordingReader.read(
          directory,
          prefix,
          e -> {
            write(e, out);
            n[0]++;
            return true;
          });
    } catch (UncheckedIOException e) {
      throw e.getCause();
    }
    out.flush();
    return n[0];
  }

  private void write(RecordedEvent e, OutputStream out) {
    String session = sessionNames.getOrDefault(e.session(), Integer.toString(e.session()));
    long ts = e.timestampNanos();
    EventType type = e.type() == null ? EventType.MARK : e.type();
    try {
      switch (type) {
        case MESSAGE_IN, MESSAGE_OUT, GARBLED -> {
          messages.encode(ts, type != EventType.MESSAGE_OUT, session, e.buffer(), e.payloadOffset(), e.payloadLength());
          out.write(messages.buffer().toByteArray(0, messages.length()));
          return;
        }
        default -> {}
      }
      int len =
          switch (type) {
            case SESSION_STATE -> events.sessionState(ts, session, Integer.toString(e.a()), e.payloadText());
            case REJECT -> events.reject(ts, session, e.a(), e.rejectReason(), e.rejectRefTag(), e.payloadText());
            case SEQUENCE_GAP -> events.sequenceGap(ts, session, e.b(), e.a());
            case ERROR -> events.error(ts, session, "recorded", e.payloadText());
            default -> events.mark(ts, EcsEventEncoder.Level.INFO, session, e.payloadText());
          };
      out.write(events.buffer().toByteArray(0, len));
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
  }
}
