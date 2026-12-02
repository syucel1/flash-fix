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
import io.turingfix.tagvalue.Framer;
import io.turingfix.tagvalue.MessageView;
import io.turingfix.tagvalue.SwarTokenizer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * An initiator and an acceptor wired back to back through queues, with real framing, tokenizing
 * and FIX 4.4 validation in between, and a clock that only moves when told to. Every message
 * either side sends is kept (SOH shown as '|') for assertions.
 */
final class SessionPair {

  static final long T0 = 1_796_119_200_000_000_000L; // 2026-12-01T10:00:00Z
  static final long SECOND = 1_000_000_000L;
  private static final CompiledDictionary FIX44 = CompiledDictionary.compile(BundledDictionaries.load(Version.FIX44));

  long now = T0;
  final Side client;
  final Side broker;

  SessionPair(SessionSettings clientSettings, SessionSettings brokerSettings) {
    client = new Side("client", clientSettings);
    broker = new Side("broker", brokerSettings);
    client.peer = broker;
    broker.peer = client;
  }

  static SessionPair fix44() {
    SessionId id = new SessionId("FIX.4.4", "CLIENT", "BROKER");
    return new SessionPair(SessionSettings.initiator(id, 30), SessionSettings.acceptor(id.reverse()));
  }

  /** Both connect; the client logs on; everything is delivered. */
  SessionPair logon() {
    connect();
    pump();
    return this;
  }

  void connect() {
    broker.connected = true;
    client.connected = true;
    broker.session.connected(now);
    client.session.connected(now);
  }

  /** Delivers queued messages in both directions until nothing moves. */
  void pump() {
    for (int i = 0; i < 10_000; i++) {
      boolean moved = client.deliverOne() | broker.deliverOne();
      if (!moved) {
        return;
      }
    }
    throw new IllegalStateException("message storm");
  }

  /** Moves time forward in one-second steps, running both timers and delivering as it goes. */
  void advance(long seconds) {
    for (long s = 0; s < seconds; s++) {
      now += SECOND;
      client.session.onTimer(now);
      broker.session.onTimer(now);
      pump();
    }
  }

  /** One side of the pair. */
  final class Side implements SessionHandler {

    final String name;
    final Session session;
    final List<String> sent = new ArrayList<>();
    final List<String> received = new ArrayList<>();
    final List<String> events = new ArrayList<>();
    final Deque<byte[]> inbox = new ArrayDeque<>();
    Side peer;
    boolean connected;
    boolean closeWhenDrained;
    String refuseLogon;
    java.util.function.Predicate<MessageView> resendFilter;
    boolean dropOutbound;

    private final Framer framer = new Framer(64 * 1024, true);
    private final SwarTokenizer tokenizer = new SwarTokenizer(DataFieldTags.defaults());
    private final Validator validator = new Validator(FIX44, ValidationSettings.DEFAULTS);
    private final FieldIndex fields = new FieldIndex(512);
    private final MessageStructure structure = new MessageStructure(512, 10_000);
    private final ValidationResult result = new ValidationResult();

    Side(String name, SessionSettings settings) {
      this.name = name;
      this.session = new Session(settings, new InMemoryMessageStore(), this);
    }

    @Override
    public void send(Bytes buffer, int offset, int length) {
      byte[] copy = buffer.toByteArray(offset, length);
      sent.add(new String(copy, StandardCharsets.ISO_8859_1).replace('\u0001', '|'));
      if (connected && !dropOutbound) {
        peer.inbox.add(copy);
      }
    }

    @Override
    public void disconnect(String reason) {
      events.add("disconnect: " + reason);
      connected = false;
      // like a socket: the peer still reads what was already sent, then sees the close
      peer.closeWhenDrained = true;
    }

    @Override
    public String onLogonRequest(SessionId id, MessageView logon) {
      return refuseLogon;
    }

    @Override
    public void onLogon(SessionId id) {
      events.add("logon");
    }

    @Override
    public boolean onResend(SessionId id, MessageView message) {
      return resendFilter == null || resendFilter.test(message);
    }

    /** Queues a hand-made message for this side ("35=D|49=...", '|' for SOH, no 8/9/10). */
    void inject(String beginString, String body) {
      inbox.add(io.turingfix.tagvalue.FixMessages.build(beginString, body).getBytes(StandardCharsets.ISO_8859_1));
    }

    @Override
    public void onLogout(SessionId id, String reason) {
      events.add("logout: " + reason);
    }

    @Override
    public void onApplicationMessage(SessionId id, MessageView m) {
      events.add("app " + m.msgType() + " " + m.seqNum());
    }

    @Override
    public void onRejectSent(SessionId id, int refSeqNum, int reason, int refTag, String text) {
      events.add("reject sent " + refSeqNum + " reason=" + reason + " tag=" + refTag);
    }

    @Override
    public void onRejectReceived(SessionId id, MessageView reject) {
      events.add("reject received " + reject.longValue(45));
    }

    @Override
    public void onSequenceGap(SessionId id, int expected, int got) {
      events.add("gap " + expected + ".." + got);
    }

    /** Hands one queued inbound message to the session; false if there was none. */
    boolean deliverOne() {
      byte[] raw = inbox.poll();
      if (raw == null) {
        if (closeWhenDrained) {
          closeWhenDrained = false;
          connected = false;
          session.disconnected(now);
        }
        return false;
      }
      received.add(new String(raw, StandardCharsets.ISO_8859_1).replace('\u0001', '|'));
      Bytes b = Bytes.wrap(raw);
      int framed = framer.frame(b, 0, raw.length);
      if (framed != raw.length || tokenizer.tokenize(b, 0, raw.length, fields) < 0) {
        throw new IllegalStateException(name + " got a broken message: " + received.get(received.size() - 1));
      }
      if (validator.validate(b, fields, structure, result)) {
        session.onMessage(now, b, 0, raw.length, fields);
      } else {
        session.onInvalid(now, b, 0, raw.length, fields, result.reason(), result.refTag(), result.describe());
      }
      return true;
    }

    /** Sends a NewOrderSingle from this side; returns its MsgSeqNum. */
    int sendOrder(String clOrdId) {
      session.newMessage("D", now)
          .putAscii(11, clOrdId)
          .putChar(21, '1')
          .putAscii(55, "VOD.L")
          .putChar(54, '1')
          .putUtcTimestamp(60, now, io.turingfix.core.time.TimestampPrecision.MILLIS)
          .putLong(38, 100)
          .putChar(40, '1');
      return session.send(now);
    }

    /** Last message sent whose MsgType matches. */
    String lastSent(String msgType) {
      for (int i = sent.size() - 1; i >= 0; i--) {
        if (sent.get(i).contains("|35=" + msgType + "|")) {
          return sent.get(i);
        }
      }
      return null;
    }

    long countSent(String msgType) {
      return sent.stream().filter(s -> s.contains("|35=" + msgType + "|")).count();
    }
  }
}
