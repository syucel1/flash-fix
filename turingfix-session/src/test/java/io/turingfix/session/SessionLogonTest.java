package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Logon gatekeeping, NextExpectedMsgSeqNum(789) and SendingTime accuracy. */
class SessionLogonTest {

  private static final SessionId ID = new SessionId("FIX.4.4", "CLIENT", "BROKER");

  @Test
  void aRefusedLogonGetsALogoutWithTheReason() {
    SessionPair p = SessionPair.fix44();
    p.broker.refuseLogon = "bad password";
    p.logon();
    assertThat(p.broker.lastSent("5")).contains("|58=bad password|");
    assertThat(p.broker.events).containsExactly("logout: bad password", "disconnect: logon refused: bad password");
    assertThat(p.client.events).contains("logout: bad password");
    assertThat(p.client.session.state()).isEqualTo(SessionState.DISCONNECTED);
    assertThat(p.broker.countSent("A")).isZero();
  }

  @Test
  void encryptionIsRefused() {
    SessionPair p = SessionPair.fix44();
    p.broker.connected = true;
    p.broker.session.connected(p.now);
    p.broker.inject("FIX.4.4", "35=A|49=CLIENT|56=BROKER|34=1|52=20261201-10:00:00.000|98=1|108=30");
    p.pump();
    assertThat(p.broker.lastSent("5")).contains("|58=EncryptMethod not supported|");
    assertThat(p.broker.session.state()).isEqualTo(SessionState.DISCONNECTED);
  }

  @Test
  void nextExpectedMsgSeqNumOnLogon() {
    SessionPair p = new SessionPair(SessionSettings.initiator(ID, 30).withNextExpectedMsgSeqNum(true), SessionSettings.acceptor(ID.reverse()).withNextExpectedMsgSeqNum(true));
    p.logon();
    assertThat(p.client.sent.get(0)).contains("|789=1|");
    assertThat(p.broker.lastSent("A")).contains("|34=1|").contains("|789=2|");
  }

  @Test
  void missedMessagesAreReplayedOnLogonWithoutAResendRequest() {
    SessionPair p = new SessionPair(SessionSettings.initiator(ID, 30).withNextExpectedMsgSeqNum(true), SessionSettings.acceptor(ID.reverse()).withNextExpectedMsgSeqNum(true));
    p.logon();
    p.client.dropOutbound = true;
    p.client.sendOrder("A2");
    p.client.sendOrder("A3");
    p.client.sendOrder("A4");
    p.client.dropOutbound = false;

    // connection drops and comes back
    p.client.session.disconnected(p.now);
    p.broker.session.disconnected(p.now);
    p.client.inbox.clear();
    p.broker.inbox.clear();
    int sentBefore = p.broker.sent.size();
    p.logon();

    assertThat(p.client.lastSent("A")).contains("|34=5|").contains("|789=2|");
    assertThat(p.broker.lastSent("A")).contains("|34=2|").contains("|789=2|");
    assertThat(p.broker.sent.subList(sentBefore, p.broker.sent.size())).noneMatch(s -> s.contains("|35=2|"));
    assertThat(p.broker.events).containsSubsequence("gap 2..5", "app D 2", "app D 3", "app D 4");
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(6); // the Logon (5) counts too
    assertThat(p.broker.session.isResending()).isFalse();

    p.client.sendOrder("A6");
    p.pump();
    assertThat(p.broker.events).endsWith("app D 6");
  }

  @Test
  void staleSendingTimeIsRejected() {
    SessionPair p = SessionPair.fix44().logon();
    p.broker.inject("FIX.4.4", "35=0|49=CLIENT|56=BROKER|34=2|52=20261201-09:56:00.000"); // four minutes old
    p.pump();
    assertThat(p.broker.events).contains("reject sent 2 reason=10 tag=52", "logout: SendingTime accuracy problem");
    assertThat(p.broker.lastSent("3")).contains("|371=52|372=0|373=10|");
  }

  @Test
  void origSendingTimeAfterSendingTimeIsRejected() {
    SessionPair p = SessionPair.fix44().logon();
    p.broker.inject("FIX.4.4", "35=0|49=CLIENT|56=BROKER|34=2|43=Y|52=20261201-10:00:00.000|122=20261201-10:00:05.000");
    p.pump();
    assertThat(p.broker.events).contains("reject sent 2 reason=10 tag=52");
  }

  @Test
  void latencyCheckCanBeSwitchedOff() {
    SessionPair p = new SessionPair(SessionSettings.initiator(ID, 30), SessionSettings.acceptor(ID.reverse()).withLatencyCheck(false, 120));
    p.logon();
    p.broker.inject("FIX.4.4", "35=0|49=CLIENT|56=BROKER|34=2|52=20261201-09:00:00.000");
    p.pump();
    assertThat(p.broker.session.state()).isEqualTo(SessionState.LOGGED_ON);
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(3);
  }
}
