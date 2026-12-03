package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;

import io.turingfix.session.SessionModelChecker.Event;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Bounded model check of the session pair. Exhaustive to depth 3 (about a thousand sequences)
 * plus random walks of 16 events; depth 4 takes ~15 s and is worth running by hand after
 * touching sequence or resend handling ({@code new SessionModelChecker().exhaustive(4)}).
 */
class SessionModelCheckTest {

  @Test
  void everyShortSequenceRecovers() {
    SessionModelChecker mc = new SessionModelChecker();
    for (int depth = 1; depth <= 3; depth++) {
      assertThat(mc.exhaustive(depth)).as("depth %d", depth).isNull();
    }
    assertThat(mc.runs()).isEqualTo(9 + 81 + 729);
  }

  @Test
  void randomWalksRecover() {
    assertThat(new SessionModelChecker().random(2026, 1500, 16)).isNull();
  }

  @Test
  void lostOrdersBehindALogoutStillArrive() {
    // a lost order, then a Logout the broker sees with a gap in front of it, then a reconnect
    List<Event> events = List.of(Event.CLIENT_ORDER_LOST, Event.CLIENT_LOGOUT, Event.DELIVER_ALL, Event.RECONNECT, Event.CLIENT_ORDER);
    assertThat(new SessionModelChecker().check(events)).isNull();
  }
}
