package io.turingfix.session;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Drives a {@link SessionPair} through every short sequence of events (and many longer random
 * ones), then lets the network heal and checks what a FIX session promises: every order the client
 * sent reaches the broker's application exactly once and in order, nothing throws, and both sides
 * end up logged on with their sequence numbers in step.
 *
 * <p>The events are the ones that go wrong in practice: messages lost on the way, messages stuck
 * in flight while time passes, logouts and reconnects at awkward moments.
 */
final class SessionModelChecker {

  enum Event {
    CLIENT_ORDER,
    CLIENT_ORDER_LOST,
    BROKER_ORDER,
    DELIVER_TO_BROKER,
    DELIVER_TO_CLIENT,
    DELIVER_ALL,
    WAIT_10S,
    CLIENT_LOGOUT,
    RECONNECT
  }

  /** What went wrong, with the events that led there so it can be replayed. */
  record Violation(List<Event> events, String problem) {
    @Override
    public String toString() {
      return problem + " after " + events;
    }
  }

  private int runs;

  int runs() {
    return runs;
  }

  /** Every sequence of exactly {@code depth} events; the first violation found, or null. */
  Violation exhaustive(int depth) {
    Event[] all = Event.values();
    int[] digits = new int[depth];
    List<Event> events = new ArrayList<>(depth);
    while (true) {
      events.clear();
      for (int d : digits) {
        events.add(all[d]);
      }
      Violation v = check(events);
      if (v != null) {
        return v;
      }
      int i = depth - 1;
      while (i >= 0 && ++digits[i] == all.length) {
        digits[i--] = 0;
      }
      if (i < 0) {
        return null;
      }
    }
  }

  /** {@code walks} random sequences of {@code length} events. */
  Violation random(long seed, int walks, int length) {
    SplittableRandom rnd = new SplittableRandom(seed);
    Event[] all = Event.values();
    for (int w = 0; w < walks; w++) {
      List<Event> events = new ArrayList<>(length);
      for (int i = 0; i < length; i++) {
        events.add(all[rnd.nextInt(all.length)]);
      }
      Violation v = check(events);
      if (v != null) {
        return v;
      }
    }
    return null;
  }

  /** Runs one sequence from a fresh logged-on pair, heals, and checks the invariants. */
  Violation check(List<Event> events) {
    runs++;
    SessionPair p = SessionPair.fix44().logon();
    List<String> clientOrders = new ArrayList<>();
    int next = 0;
    try {
      for (Event e : events) {
        switch (e) {
          case CLIENT_ORDER -> sendOrder(p, clientOrders, "C" + next++, false);
          case CLIENT_ORDER_LOST -> sendOrder(p, clientOrders, "C" + next++, true);
          case BROKER_ORDER -> {
            if (p.broker.session.state().isLoggedOn()) {
              p.broker.sendOrder("B" + next++);
            }
          }
          case DELIVER_TO_BROKER -> p.broker.deliverOne();
          case DELIVER_TO_CLIENT -> p.client.deliverOne();
          case DELIVER_ALL -> p.pump();
          case WAIT_10S -> p.advance(10);
          case CLIENT_LOGOUT -> {
            if (p.client.session.state().isLoggedOn()) {
              p.client.session.logout(p.now, "bye");
            }
          }
          case RECONNECT -> reconnect(p);
        }
        String broken = stepInvariants(p);
        if (broken != null) {
          return new Violation(events, broken);
        }
      }
      heal(p);
    } catch (RuntimeException ex) {
      return new Violation(events, "threw " + ex);
    }
    return finalInvariants(p, clientOrders, events);
  }

  private static void sendOrder(SessionPair p, List<String> orders, String id, boolean lost) {
    if (!p.client.session.state().isLoggedOn()) {
      return;
    }
    p.client.dropOutbound = lost;
    try {
      p.client.sendOrder(id);
    } finally {
      p.client.dropOutbound = false;
    }
    orders.add(id);
  }

  private static void reconnect(SessionPair p) {
    p.client.inbox.clear();
    p.broker.inbox.clear();
    p.client.closeWhenDrained = false;
    p.broker.closeWhenDrained = false;
    p.client.connected = false;
    p.broker.connected = false;
    p.client.session.disconnected(p.now);
    p.broker.session.disconnected(p.now);
    p.now += SessionPair.SECOND;
    p.connect();
  }

  /** Stop losing messages, reconnect if either side gave up, and give it time to settle. */
  private static void heal(SessionPair p) {
    p.pump();
    for (int attempt = 0; attempt < 3; attempt++) {
      if (!p.client.session.state().isLoggedOn() || !p.broker.session.state().isLoggedOn()) {
        reconnect(p);
        p.pump();
      }
      p.advance(70);
    }
  }

  private static String stepInvariants(SessionPair p) {
    for (SessionPair.Side s : List.of(p.client, p.broker)) {
      List<Long> seqs = appSeqs(s);
      for (int i = 1; i < seqs.size(); i++) {
        if (seqs.get(i) <= seqs.get(i - 1)) {
          return s.name + " application saw MsgSeqNum " + seqs.get(i) + " after " + seqs.get(i - 1);
        }
      }
      if (s.session.heldMessages() > 0 && !s.session.isResending() && s.session.state().isLoggedOn()) {
        return s.name + " is holding messages with no resend outstanding";
      }
    }
    return null;
  }

  private static List<Long> appSeqs(SessionPair.Side s) {
    List<Long> out = new ArrayList<>();
    for (String e : s.events) {
      if (e.startsWith("app D ")) {
        out.add(Long.parseLong(e.substring(6)));
      }
    }
    return out;
  }

  private static Violation finalInvariants(SessionPair p, List<String> clientOrders, List<Event> events) {
    if (!p.client.session.state().isLoggedOn() || !p.broker.session.state().isLoggedOn()) {
      return new Violation(events, "didn't recover: client " + p.client.session.state() + ", broker " + p.broker.session.state());
    }
    java.util.Map<Long, String> idBySeq = new java.util.HashMap<>();
    for (String r : p.broker.received) {
      if (r.contains("|35=D|")) {
        int at = r.indexOf("|11=") + 4;
        idBySeq.put(seqOf(r), r.substring(at, r.indexOf('|', at)));
      }
    }
    List<String> delivered = new ArrayList<>();
    for (long seq : appSeqs(p.broker)) {
      delivered.add(idBySeq.get(seq));
    }
    if (!delivered.equals(clientOrders)) {
      return new Violation(events, "broker application got " + delivered + ", client sent " + clientOrders);
    }
    if (p.client.session.store().nextSenderSeqNum() != p.broker.session.store().nextTargetSeqNum()
        || p.broker.session.store().nextSenderSeqNum() != p.client.session.store().nextTargetSeqNum()) {
      return new Violation(events, "sequence numbers out of step");
    }
    return null;
  }

  private static long seqOf(String message) {
    int i = message.indexOf("|34=") + 4;
    return Long.parseLong(message.substring(i, message.indexOf('|', i)));
  }
}
