package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Messages that arrive ahead of a gap, and ResendRequests split into chunks. */
class SessionResendTest {

  private static final SessionId ID = new SessionId("FIX.4.4", "CLIENT", "BROKER");

  @Test
  void messagesAfterAGapAreHeldNotThrownAway() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.client.sendOrder("LOST");
    p.client.dropOutbound = false;
    p.client.sendOrder("O3");
    p.broker.deliverOne();
    assertThat(p.broker.session.heldMessages()).isEqualTo(1);
    assertThat(p.broker.session.isResending()).isTrue();

    p.client.sendOrder("O4");
    p.client.sendOrder("O5");
    p.broker.deliverOne();
    p.broker.deliverOne();
    assertThat(p.broker.session.heldMessages()).isEqualTo(3);
    assertThat(p.broker.countSent("2")).as("one ResendRequest covers the lot").isEqualTo(1);

    p.pump();
    assertThat(p.broker.events).containsExactly("logon", "gap 2..3", "app D 2", "app D 3", "app D 4", "app D 5");
    assertThat(p.broker.session.heldMessages()).isZero();
    assertThat(p.broker.session.isResending()).isFalse();
    assertThat(p.broker.session.store().nextTargetSeqNum()).isEqualTo(6);
  }

  @Test
  void heldMessagesSkippedByAGapFillAreDropped() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.dropOutbound = true;
    p.advance(30); // a heartbeat (seq 2) is lost
    p.client.dropOutbound = false;
    p.client.sendOrder("O3");
    p.pump();
    assertThat(p.broker.events).containsExactly("logon", "gap 2..3", "app D 3");
    assertThat(p.broker.session.heldMessages()).isZero();
  }

  @Test
  void resendRequestsComeInChunks() {
    SessionPair p = new SessionPair(SessionSettings.initiator(ID, 30), SessionSettings.acceptor(ID.reverse()).withResendRequestChunkSize(2));
    p.logon();
    p.client.dropOutbound = true;
    for (int i = 2; i <= 6; i++) {
      p.client.sendOrder("LOST" + i);
    }
    p.client.dropOutbound = false;
    p.client.sendOrder("O7");
    p.pump();

    List<String> requests = p.broker.sent.stream().filter(s -> s.contains("|35=2|")).map(s -> s.substring(s.indexOf("|7=") + 1, s.indexOf("|10="))).toList();
    assertThat(requests).containsExactly("7=2|16=3", "7=4|16=5", "7=6|16=6");
    assertThat(p.broker.events).containsExactly("logon", "gap 2..7", "app D 2", "app D 3", "app D 4", "app D 5", "app D 6", "app D 7");
    assertThat(p.broker.session.isResending()).isFalse();
  }

  @Test
  void chunkSizeComesFromSettings() {
    SessionSettings s =
        SessionSettings.from(
            java.util.Map.of(
                "ConnectionType", "acceptor", "BeginString", "FIX.4.4", "SenderCompID", "B", "TargetCompID", "C",
                "ResendRequestChunkSize", "500", "MaxLatency", "30", "CheckLatency", "N", "EnableNextExpectedMsgSeqNum", "Y"));
    assertThat(s.resendRequestChunkSize()).isEqualTo(500);
    assertThat(s.maxLatencySeconds()).isEqualTo(30);
    assertThat(s.checkLatency()).isFalse();
    assertThat(s.enableNextExpectedMsgSeqNum()).isTrue();
  }

  @Test
  void aSlowResendDoesntMakeHeldMessagesStale() {
    SessionId id = new SessionId("FIX.4.4", "CLIENT", "BROKER");
    SessionPair p = new SessionPair(SessionSettings.initiator(id, 30), SessionSettings.acceptor(id.reverse()).withLatencyCheck(true, 5)).logon();
    p.client.dropOutbound = true;
    p.client.sendOrder("LOST");
    p.client.dropOutbound = false;
    p.client.sendOrder("HELD");
    p.broker.deliverOne(); // held; the ResendRequest goes out
    p.now += 10 * SessionPair.SECOND; // longer than MaxLatency before the gap is filled
    p.pump();
    assertThat(p.broker.events).containsExactly("logon", "gap 2..3", "app D 2", "app D 3");
    assertThat(p.broker.session.state()).isEqualTo(SessionState.LOGGED_ON);
  }
}
