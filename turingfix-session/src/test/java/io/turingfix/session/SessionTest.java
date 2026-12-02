package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SessionTest {

  @Test
  void logonHandshake() {
    SessionPair p = SessionPair.fix44().logon();
    assertThat(p.client.session.state()).isEqualTo(SessionState.LOGGED_ON);
    assertThat(p.broker.session.state()).isEqualTo(SessionState.LOGGED_ON);
    assertThat(p.client.sent).containsExactly(
        "8=FIX.4.4|9=67|35=A|49=CLIENT|56=BROKER|34=1|52=20261201-10:00:00.000|98=0|108=30|10=102|");
    assertThat(p.broker.lastSent("A")).contains("|49=BROKER|56=CLIENT|34=1|").contains("|108=30|");
    assertThat(p.client.events).containsExactly("logon");
    assertThat(p.broker.session.heartBtIntSeconds()).isEqualTo(30); // taken from the initiator
    assertThat(p.client.session.store().nextTargetSeqNum()).isEqualTo(2);
  }

  @Test
  void applicationMessagesArriveInOrder() {
    SessionPair p = SessionPair.fix44().logon();
    assertThat(p.client.sendOrder("O1")).isEqualTo(2);
    assertThat(p.client.sendOrder("O2")).isEqualTo(3);
    p.pump();
    assertThat(p.broker.events).containsExactly("logon", "app D 2", "app D 3");
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(4);
  }

  @Test
  void sendingRequiresALoggedOnSession() {
    SessionPair p = SessionPair.fix44();
    assertThatThrownBy(() -> p.client.sendOrder("O1")).isInstanceOf(IllegalStateException.class).hasMessageContaining("not logged on");
    p.logon();
    p.client.session.newMessage("D", p.now);
    assertThatThrownBy(() -> p.client.session.newMessage("D", p.now)).hasMessageContaining("not sent yet");
  }

  @Test
  void heartbeatsWhenIdle() {
    SessionPair p = SessionPair.fix44().logon();
    p.advance(29);
    assertThat(p.client.countSent("0")).isZero();
    p.advance(1);
    assertThat(p.client.countSent("0")).isEqualTo(1);
    assertThat(p.broker.countSent("0")).isEqualTo(1);
    p.advance(60);
    assertThat(p.client.countSent("0")).isEqualTo(3);
    assertThat(p.client.countSent("1")).isZero(); // heartbeats keep both sides happy
  }

  @Test
  void silenceTriggersATestRequestAndTheAnswerClearsIt() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.advance(44); // nearly 1.5 x HeartBtInt without hearing from the client
    p.client.dropOutbound = false;
    p.advance(1);
    assertThat(p.broker.countSent("1")).isEqualTo(1);
    assertThat(p.broker.lastSent("1")).contains("|112=TEST-1|");
    assertThat(p.client.lastSent("0")).contains("|112=TEST-1|");
    p.advance(120); // answered, so no second TestRequest and no disconnect
    assertThat(p.broker.countSent("1")).isEqualTo(1);
    assertThat(p.broker.session.state()).isEqualTo(SessionState.LOGGED_ON);
  }

  @Test
  void noAnswerToTestRequestDisconnects() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.advance(95);
    assertThat(p.broker.events).contains("logout: no response to TestRequest");
    assertThat(p.broker.events).anyMatch(e -> e.startsWith("disconnect: no response to TestRequest TEST-1"));
    assertThat(p.broker.session.state()).isEqualTo(SessionState.DISCONNECTED);
  }

  @Test
  void aLostMessageIsResentWithPossDup() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.client.sendOrder("LOST"); // seq 2 never arrives
    p.client.dropOutbound = false;
    p.client.sendOrder("O3"); // seq 3 shows the gap
    p.pump();
    assertThat(p.broker.events).containsSubsequence("gap 2..3", "app D 2", "app D 3");
    assertThat(p.broker.lastSent("2")).contains("|7=2|16=0|");
    assertThat(p.client.sent).anyMatch(s -> s.contains("|35=D|") && s.contains("|34=2|") && s.contains("|43=Y|") && s.contains("|122=") && s.contains("|11=LOST|"));
    assertThat(p.broker.session.isResending()).isFalse();
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(4);
  }

  @Test
  void sessionMessagesInAResendBecomeAGapFill() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.advance(30); // client heartbeat, seq 2, is lost
    p.client.dropOutbound = false;
    p.client.sendOrder("O3");
    p.pump();
    String gapFill = p.client.lastSent("4");
    assertThat(gapFill).contains("|34=2|43=Y|").contains("|123=Y|36=3|");
    assertThat(p.broker.events).contains("app D 3");
    assertThat(p.client.countSent("0")).isEqualTo(1); // the heartbeat itself is not resent
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(4);
  }

  @Test
  void resendOfOnlySessionMessagesEndsWithOneGapFill() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.advance(61); // heartbeat seq 2 and the TestRequest answer seq 3 are lost
    p.client.dropOutbound = false;
    p.advance(20); // heartbeat seq 4 arrives and shows the gap
    assertThat(p.broker.events).contains("gap 2..4");
    assertThat(p.client.lastSent("4")).contains("|34=2|43=Y|").contains("|36=5|");
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(5);
    assertThat(p.broker.session.state()).isEqualTo(SessionState.LOGGED_ON);
  }

  @Test
  void duplicatesAreIgnored() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.sendOrder("O2");
    p.pump();
    String resent = p.client.sent.get(p.client.sent.size() - 1).replace("|52=", "|43=Y|122=20261201-10:00:00.000|52=");
    // deliver the same order again as a PossDup copy: nothing happens
    p.broker.inbox.add(io.turingfix.tagvalue.FixMessages.build("FIX.4.4", resent.substring(resent.indexOf("35="), resent.indexOf("|10="))).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
    p.pump();
    assertThat(p.broker.events).containsExactly("logon", "app D 2");
  }

  @Test
  void sequenceTooLowEndsTheSession() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.session.store().setNextSenderSeqNum(1);
    p.client.sendOrder("O1");
    p.pump();
    assertThat(p.broker.lastSent("5")).contains("|58=MsgSeqNum too low, expecting 2 but received 1|");
    assertThat(p.broker.session.state()).isEqualTo(SessionState.DISCONNECTED);
  }

  @Test
  void logoutHandshake() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.session.logout(p.now, "end of day");
    assertThat(p.client.session.state()).isEqualTo(SessionState.LOGOUT_SENT);
    p.pump();
    assertThat(p.broker.events).contains("logout: end of day");
    assertThat(p.broker.countSent("5")).isEqualTo(1);
    assertThat(p.client.events).contains("logout: logout");
    assertThat(p.client.session.state()).isEqualTo(SessionState.DISCONNECTED);
  }

  @Test
  void unansweredLogoutTimesOut() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.client.session.logout(p.now, "bye");
    p.advance(2);
    assertThat(p.client.events).contains("logout: logout timeout", "disconnect: logout timeout");
  }

  @Test
  void resetSeqNumFlagOnLogon() {
    SessionId id = new SessionId("FIX.4.4", "CLIENT", "BROKER");
    SessionPair p = new SessionPair(SessionSettings.initiator(id, 30).withResetOnLogon(true), SessionSettings.acceptor(id.reverse()));
    p.broker.session.store().setNextTargetSeqNum(500);
    p.broker.session.store().setNextSenderSeqNum(700);
    p.logon();
    assertThat(p.client.sent.get(0)).contains("|141=Y|");
    assertThat(p.broker.lastSent("A")).contains("|34=1|").contains("|141=Y|");
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(2);
    assertThat(p.broker.session.state()).isEqualTo(SessionState.LOGGED_ON);
  }

  @Test
  void logonWithAHigherSequenceNumberAsksForTheGap() {
    SessionPair p = SessionPair.fix44();
    p.client.session.store().setNextSenderSeqNum(5);
    p.logon();
    assertThat(p.broker.events).contains("logon", "gap 1..5");
    assertThat(p.client.lastSent("4")).contains("|34=1|").contains("|36=6|");
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(6);
  }

  @Test
  void wrongCompIdIsRejectedAndLoggedOut() {
    SessionId id = new SessionId("FIX.4.4", "CLIENT", "BROKER");
    SessionPair p = new SessionPair(SessionSettings.initiator(id, 30), SessionSettings.acceptor(new SessionId("FIX.4.4", "BROKER", "SOMEONE_ELSE")));
    p.logon();
    assertThat(p.broker.events).contains("reject sent 1 reason=9 tag=0", "logout: CompID problem");
    assertThat(p.broker.session.state()).isEqualTo(SessionState.DISCONNECTED);
  }

  @Test
  void invalidMessagesAreRejectedAndConsumeTheirSequenceNumber() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.session.newMessage("D", p.now)
        .putAscii(11, "BAD")
        .putChar(21, '1')
        .putAscii(55, "VOD.L")
        .putChar(54, 'Q')
        .putUtcTimestamp(60, p.now, io.turingfix.core.time.TimestampPrecision.MILLIS)
        .putLong(38, 100)
        .putChar(40, '1');
    p.client.session.send(p.now);
    p.client.sendOrder("GOOD");
    p.pump();
    assertThat(p.broker.events).containsExactly("logon", "reject sent 2 reason=5 tag=54", "app D 3");
    assertThat(p.broker.lastSent("3")).contains("|45=2|371=54|372=D|373=5|");
    assertThat(p.client.events).contains("reject received 2");
  }

  @Test
  void logonTimeout() {
    SessionPair p = SessionPair.fix44();
    p.broker.connected = true;
    p.broker.session.connected(p.now);
    p.advance(10);
    assertThat(p.broker.events).contains("disconnect: logon timeout");
  }

  @Test
  void firstMessageMustBeALogon() {
    SessionPair p = SessionPair.fix44().logon();
    p.broker.session.disconnected(p.now);
    p.broker.session.connected(p.now);
    p.client.sendOrder("O1");
    p.pump();
    assertThat(p.broker.events).contains("disconnect: first message is not a Logon");
  }

  @Test
  void fix41AsksForResendsUpTo999999() {
    SessionId id = new SessionId("FIX.4.1", "CLIENT", "BROKER");
    SessionPair p = new SessionPair(SessionSettings.initiator(id, 30), SessionSettings.acceptor(id.reverse()));
    p.client.session.store().setNextSenderSeqNum(3);
    p.connect();
    p.broker.deliverOne(); // just the client's Logon
    assertThat(p.broker.lastSent("2")).contains("|7=1|16=999999|");
  }
}
