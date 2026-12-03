package io.turingfix.session;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.dictionary.BundledDictionaries;
import io.turingfix.dictionary.Version;
import io.turingfix.dictionary.runtime.CompiledDictionary;
import io.turingfix.dictionary.runtime.MessageStructure;
import io.turingfix.dictionary.runtime.ValidationResult;
import io.turingfix.dictionary.runtime.ValidationSettings;
import io.turingfix.dictionary.runtime.Validator;
import io.turingfix.tagvalue.DataFieldTags;
import io.turingfix.tagvalue.FieldIndex;
import io.turingfix.tagvalue.FixMessages;
import io.turingfix.tagvalue.Framer;
import io.turingfix.tagvalue.MessageView;
import io.turingfix.tagvalue.SwarTokenizer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs an acceptance script against a lone acceptor session, in the spirit of the QuickFIX
 * acceptance suite. One command per line, '|' for SOH, '#' starts a comment:
 *
 * <pre>
 * iCONNECT          the counterparty connects
 * I8=FIX.4.4|35=..  the counterparty sends this (BodyLength and CheckSum are filled in)
 * E8=FIX.4.4|35=..  the session must have sent exactly this next
 * eDISCONNECT       the session must have dropped the connection (after everything above)
 * iDISCONNECT       the counterparty drops the connection
 * T+30              thirty seconds pass, one timer tick per second
 * </pre>
 *
 * In I lines {@code <TIME>}, {@code <TIME-n>} and {@code <TIME+n>} become a UTC timestamp n
 * seconds from the script's clock. E lines ignore BodyLength, CheckSum, SendingTime and
 * OrigSendingTime, and a value of {@code *} matches anything.
 */
final class ScriptRunner implements SessionHandler {

  static final long T0 = SessionPair.T0;
  private static final long SECOND = 1_000_000_000L;
  private static final Set<String> IGNORED = Set.of("9", "10", "52", "122");
  private static final Set<String> HEADER = Set.of("8", "35", "34", "43", "49", "50", "56", "57", "97", "115", "128", "142", "143", "369", "627", "1128");
  private static final Pattern TIME = Pattern.compile("<TIME([+-]\\d+)?>");
  private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd-HH:mm:ss.SSS").withZone(ZoneOffset.UTC);

  private final Session session;
  private final Validator validator;
  private final Framer framer = new Framer(64 * 1024, true);
  private final SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
  private final FieldIndex fields = new FieldIndex(512);
  private final MessageStructure structure = new MessageStructure(512, 10_000);
  private final ValidationResult result = new ValidationResult();
  private final Deque<String> outbound = new ArrayDeque<>();
  private final List<String> transcript = new ArrayList<>();

  private long now = T0;
  private boolean connected;
  private String disconnectReason;

  ScriptRunner(SessionSettings settings, Version version) {
    this.session = new Session(settings, new InMemoryMessageStore(), this);
    this.validator = new Validator(CompiledDictionary.compile(BundledDictionaries.load(version)), ValidationSettings.DEFAULTS);
  }

  /** An acceptor for TW to log on to as ISLD, the names the QuickFIX scripts use. */
  static ScriptRunner fix44() {
    return new ScriptRunner(SessionSettings.acceptor(new SessionId("FIX.4.4", "ISLD", "TW")), Version.FIX44);
  }

  /** Runs every line; throws {@link ScriptFailure} at the first one that doesn't hold. */
  void run(String script) {
    String[] lines = script.split("\\R");
    for (int i = 0; i < lines.length; i++) {
      String line = lines[i].strip();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      try {
        step(line);
      } catch (ScriptFailure e) {
        throw new ScriptFailure("line " + (i + 1) + ": " + e.getMessage() + "\n" + String.join("\n", transcript));
      }
    }
    if (!outbound.isEmpty()) {
      throw new ScriptFailure("script ended with unexpected messages:\n  " + String.join("\n  ", outbound));
    }
  }

  private void step(String line) {
    if (line.equals("iCONNECT")) {
      connected = true;
      disconnectReason = null;
      session.connected(now);
    } else if (line.equals("iDISCONNECT")) {
      connected = false;
      session.disconnected(now);
    } else if (line.equals("eDISCONNECT")) {
      if (!outbound.isEmpty()) {
        throw new ScriptFailure("expected a disconnect but " + outbound.size() + " message(s) are still unmatched: " + outbound.peek());
      }
      if (disconnectReason == null) {
        throw new ScriptFailure("expected a disconnect, still connected");
      }
      transcript.add("<< disconnect: " + disconnectReason);
      connected = false;
      session.disconnected(now);
    } else if (line.startsWith("T+")) {
      long seconds = Long.parseLong(line.substring(2));
      for (long s = 0; s < seconds; s++) {
        now += SECOND;
        session.onTimer(now);
      }
    } else if (line.startsWith("I8=")) {
      inbound(line.substring(1));
    } else if (line.startsWith("E8=")) {
      expect(line.substring(1));
    } else {
      throw new ScriptFailure("don't know what to do with: " + line);
    }
  }

  private void inbound(String text) {
    if (!connected) {
      throw new ScriptFailure("sending on a closed connection");
    }
    String filled = fillTimes(text);
    int bar = filled.indexOf('|');
    String beginString = filled.substring(2, bar);
    byte[] raw = FixMessages.build(beginString, filled.substring(bar + 1)).getBytes(StandardCharsets.ISO_8859_1);
    transcript.add(">> " + new String(raw, StandardCharsets.ISO_8859_1).replace('\u0001', '|'));
    Bytes b = Bytes.wrap(raw);
    if (framer.frame(b, 0, raw.length) != raw.length || tokenizer.tokenize(b, 0, raw.length, fields) < 0) {
      throw new ScriptFailure("couldn't frame " + text);
    }
    if (validator.validate(b, fields, structure, result)) {
      session.onMessage(now, b, 0, raw.length, fields);
    } else {
      session.onInvalid(now, b, 0, raw.length, fields, result.reason(), result.refTag(), result.describe());
    }
  }

  private void expect(String expected) {
    String actual = outbound.poll();
    if (actual == null) {
      throw new ScriptFailure("expected " + expected + " but nothing was sent");
    }
    transcript.add("<< " + actual);
    Set<String> wild = new java.util.HashSet<>();
    for (String[] f : parse(expected)) {
      if (f[1].equals("*")) {
        wild.add(f[0]);
      }
    }
    if (!normalise(expected, wild).equals(normalise(actual, wild))) {
      throw new ScriptFailure("expected " + expected + "\n     got " + actual);
    }
  }

  /**
   * Header fields after MsgType can come in any order, so they're sorted; body fields keep their
   * order. Ignored tags drop out and '*' values become whatever the other side has.
   */
  private static String normalise(String message, Set<String> wild) {
    List<String[]> fields = parse(message);
    for (String[] f : fields) {
      if (wild.contains(f[0])) {
        f[1] = "*";
      }
    }
    StringBuilder sb = new StringBuilder();
    List<String> header = new ArrayList<>();
    for (String[] f : fields) {
      if (HEADER.contains(f[0]) && !f[0].equals("8") && !f[0].equals("35")) {
        header.add(f[0] + "=" + f[1]);
      }
    }
    header.sort(null);
    for (String[] f : fields) {
      if (f[0].equals("8") || f[0].equals("35")) {
        sb.append(f[0]).append('=').append(f[1]).append('|');
      }
    }
    header.forEach(h -> sb.append(h).append('|'));
    for (String[] f : fields) {
      if (!HEADER.contains(f[0])) {
        sb.append(f[0]).append('=').append(f[1]).append('|');
      }
    }
    return sb.toString();
  }

  private static List<String[]> parse(String message) {
    List<String[]> out = new ArrayList<>();
    for (String field : message.split("\\|")) {
      if (field.isEmpty()) {
        continue;
      }
      int eq = field.indexOf('=');
      String tag = field.substring(0, eq);
      if (!IGNORED.contains(tag)) {
        out.add(new String[] {tag, field.substring(eq + 1)});
      }
    }
    return out;
  }

  private String fillTimes(String text) {
    Matcher m = TIME.matcher(text);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      long offset = m.group(1) == null ? 0 : Long.parseLong(m.group(1));
      long nanos = now + offset * SECOND;
      m.appendReplacement(sb, UTC.format(Instant.ofEpochSecond(nanos / SECOND, nanos % SECOND)));
    }
    m.appendTail(sb);
    return sb.toString();
  }

  Session session() {
    return session;
  }

  @Override
  public void send(Bytes buffer, int offset, int length) {
    if (!connected) {
      return;
    }
    outbound.add(new String(buffer.toByteArray(offset, length), StandardCharsets.ISO_8859_1).replace('\u0001', '|'));
  }

  @Override
  public void disconnect(String reason) {
    disconnectReason = reason;
  }

  @Override
  public void onApplicationMessage(SessionId id, MessageView message) {
    transcript.add("   app " + message.msgType() + " " + message.seqNum());
  }

  /** A script line that didn't hold. */
  static final class ScriptFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    ScriptFailure(String message) {
      super(message);
    }
  }
}
