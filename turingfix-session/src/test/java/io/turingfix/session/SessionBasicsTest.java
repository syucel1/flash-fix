package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.turingfix.core.buffer.Bytes;
import io.turingfix.tagvalue.FixMessages;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SessionBasicsTest {

  @Test
  void sessionIds() {
    SessionId id = SessionId.parse("FIX.4.4:CLIENT->BROKER");
    assertThat(id).isEqualTo(new SessionId("FIX.4.4", "CLIENT", "BROKER"));
    assertThat(id.toString()).isEqualTo("FIX.4.4:CLIENT->BROKER");
    assertThat(id.reverse()).isEqualTo(new SessionId("FIX.4.4", "BROKER", "CLIENT"));
    assertThatThrownBy(() -> SessionId.parse("FIX.4.4 CLIENT BROKER")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SessionId("FIX.4.4", "", "B")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void settingsFromQuickFixJKeys() {
    SessionSettings s =
        SessionSettings.from(
            Map.of(
                "ConnectionType", "initiator",
                "BeginString", "FIX.4.4",
                "SenderCompID", "CLIENT",
                "TargetCompID", "BROKER",
                "HeartBtInt", "15",
                "ResetOnLogon", "Y"));
    assertThat(s.initiator()).isTrue();
    assertThat(s.heartBtIntSeconds()).isEqualTo(15);
    assertThat(s.resetOnLogon()).isTrue();
    assertThat(s.resetOnLogout()).isFalse();
    assertThat(s.checkCompId()).isTrue();
    assertThat(s.testRequestDelayMultiplier()).isEqualTo(0.5);
    assertThat(s.id().toString()).isEqualTo("FIX.4.4:CLIENT->BROKER");
    assertThatThrownBy(() -> SessionSettings.from(Map.of("ConnectionType", "initiator"))).hasMessageContaining("BeginString");
    assertThatThrownBy(
            () -> SessionSettings.from(Map.of("ConnectionType", "server", "BeginString", "FIX.4.4", "SenderCompID", "A", "TargetCompID", "B")))
        .hasMessageContaining("initiator or acceptor");
  }

  @Test
  void storeKeepsMessagesBySequenceNumber() {
    InMemoryMessageStore store = new InMemoryMessageStore(64);
    for (int seq = 1; seq <= 300; seq++) {
      if (seq == 7) {
        continue; // a gap in what was stored
      }
      Bytes b = FixMessages.bytes("message " + seq);
      store.store(seq, b, 0, b.capacity());
    }
    List<String> seen = new ArrayList<>();
    store.get(5, 9, (seq, buf, off, len) -> seen.add(seq + ":" + FixMessages.readable(buf, off, len)));
    assertThat(seen).containsExactly("5:message 5", "6:message 6", "8:message 8", "9:message 9");

    seen.clear();
    store.get(299, 5000, (seq, buf, off, len) -> seen.add(Integer.toString(seq)));
    assertThat(seen).containsExactly("299", "300");
    assertThat(store.bytesStored()).isPositive();
  }

  @Test
  void storeSequenceNumbersAndReset() {
    InMemoryMessageStore store = new InMemoryMessageStore();
    assertThat(store.nextSenderSeqNum()).isEqualTo(1);
    store.setNextSenderSeqNum(10);
    store.setNextTargetSeqNum(20);
    Bytes b = FixMessages.bytes("x");
    store.store(9, b, 0, 1);
    store.reset();
    assertThat(store.nextSenderSeqNum()).isEqualTo(1);
    assertThat(store.nextTargetSeqNum()).isEqualTo(1);
    List<Integer> seen = new ArrayList<>();
    store.get(1, 100, (seq, buf, off, len) -> seen.add(seq));
    assertThat(seen).isEmpty();
    assertThatThrownBy(() -> store.store(0, b, 0, 1)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void states() {
    assertThat(SessionState.LOGGED_ON.isLoggedOn()).isTrue();
    assertThat(SessionState.LOGON_SENT.isLoggedOn()).isFalse();
    assertThat(SessionState.DISCONNECTED.isConnected()).isFalse();
    assertThat(SessionState.LOGOUT_SENT.isConnected()).isTrue();
  }
}
