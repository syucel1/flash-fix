package io.turingfix.observability.recording;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.core.time.TimestampFormatter;
import io.turingfix.core.time.TimestampPrecision;
import io.turingfix.dictionary.runtime.SessionRejectReason;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Dumps a recording as text.
 *
 * <pre>
 * RecordingTool &lt;directory&gt; [--prefix recording] [--session N] [--type IN|OUT|STATE|...] [--limit N]
 * RecordingTool &lt;directory&gt; --ndjson [--dictionary FIX44] [--name 1=FIX.4.4:CLIENT-&gt;BROKER]...
 *
 * 20261201-10:00:00.123456789 IN      s=1 seq=12  8=FIX.4.4|9=65|35=D|...
 * 20261201-10:00:00.123470001 REJECT  s=1 seq=13  reason=5 (Value is incorrect...) tag=54
 * </pre>
 */
public final class RecordingTool {

  private RecordingTool() {}

  public static void main(String[] args) throws IOException {
    if (args.length < 1) {
      System.err.println("usage: RecordingTool <directory> [--prefix p] [--session n] [--type IN|OUT|...] [--limit n]");
      System.exit(2);
    }
    Path dir = Path.of(args[0]);
    String prefix = "recording";
    int session = -1;
    String type = null;
    long limit = Long.MAX_VALUE;
    boolean ndjson = false;
    String dictionary = null;
    java.util.Map<Integer, String> names = new java.util.HashMap<>();
    for (int i = 1; i < args.length; i++) {
      switch (args[i]) {
        case "--ndjson" -> ndjson = true;
        case "--dictionary" -> dictionary = args[++i];
        case "--name" -> {
          String[] kv = args[++i].split("=", 2);
          names.put(Integer.parseInt(kv[0]), kv[1]);
        }
        case "--prefix" -> prefix = args[++i];
        case "--session" -> session = Integer.parseInt(args[++i]);
        case "--type" -> type = args[++i].toUpperCase(Locale.ROOT);
        case "--limit" -> limit = Long.parseLong(args[++i]);
        default -> throw new IllegalArgumentException("unknown option " + args[i]);
      }
    }
    if (ndjson) {
      io.turingfix.dictionary.DataDictionary d = dictionary == null ? null : io.turingfix.dictionary.DictionaryTool.load(dictionary);
      new io.turingfix.observability.logging.RecordingNdjsonExporter("turingfix", "recording", d, names)
          .export(dir, prefix, System.out);
      return;
    }
    dump(dir, prefix, session, type, limit, System.out);
  }

  /** Writes matching events to {@code out}; returns how many were printed. */
  public static long dump(Path dir, String prefix, int session, String type, long limit, PrintStream out) throws IOException {
    TimestampFormatter formatter = new TimestampFormatter();
    Bytes ts = Bytes.allocate(32);
    long[] printed = {0};
    RecordingReader.read(
        dir,
        prefix,
        e -> {
          String name = e.type() == null ? "?" + e.typeCode() : e.type().shortName();
          if ((session >= 0 && e.session() != session) || (type != null && !type.equals(name))) {
            return true;
          }
          int n = formatter.format(ts, 0, e.timestampNanos(), TimestampPrecision.NANOS);
          StringBuilder line = new StringBuilder(160);
          line.append(new String(ts.toByteArray(0, n), StandardCharsets.US_ASCII)).append(' ');
          line.append(String.format("%-8s s=%d", name, e.session()));
          switch (e.type() == null ? EventType.MARK : e.type()) {
            case MESSAGE_IN, MESSAGE_OUT -> line.append(" seq=").append(e.a());
            case REJECT ->
                line.append(" seq=").append(e.a())
                    .append(" reason=").append(e.rejectReason())
                    .append(" (").append(SessionRejectReason.text(e.rejectReason())).append(')')
                    .append(" tag=").append(e.rejectRefTag());
            case SESSION_STATE -> line.append(" state=").append(e.a());
            case SEQUENCE_GAP -> line.append(" expected=").append(e.b()).append(" received=").append(e.a());
            default -> {}
          }
          if (e.payloadLength() > 0) {
            line.append("  ").append(e.payloadText());
          }
          if (e.truncated()) {
            line.append(" [truncated]");
          }
          out.println(line);
          return ++printed[0] < limit;
        });
    return printed[0];
  }
}
