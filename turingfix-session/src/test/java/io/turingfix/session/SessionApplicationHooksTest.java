package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Resend veto, BusinessMessageReject and weekday schedules. */
class SessionApplicationHooksTest {

  @Test
  void vetoedMessagesBecomePartOfAGapFill() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.resendFilter = m -> !"STALE".contentEquals(m.ascii(11));
    p.client.dropOutbound = true;
    p.client.sendOrder("STALE"); // 2
    p.client.sendOrder("FRESH"); // 3
    p.client.dropOutbound = false;
    p.client.sendOrder("O4");
    p.pump();
    assertThat(p.client.lastSent("4")).contains("|34=2|").contains("|36=3|");
    assertThat(p.client.sent).noneMatch(s -> s.contains("|11=STALE|") && s.contains("|43=Y|"));
    assertThat(p.client.sent).anyMatch(s -> s.contains("|11=FRESH|") && s.contains("|43=Y|"));
    assertThat(p.broker.events).containsExactly("logon", "gap 2..4", "app D 3", "app D 4");
  }

  @Test
  void businessMessageReject() {
    SessionPair p = SessionPair.fix44().logon();
    p.client.sendOrder("ORD-9");
    p.pump();
    int seq = p.broker.session.rejectBusinessMessage(p.now, 2, "D", BusinessRejectReason.UNKNOWN_SECURITY, "ORD-9", "Unknown security VOD.L");
    p.pump();
    assertThat(seq).isEqualTo(2);
    assertThat(p.broker.lastSent("j")).contains("|45=2|372=D|379=ORD-9|380=2|58=Unknown security VOD.L|");
    assertThat(p.client.events).contains("app j 2");
  }

  @Test
  void businessRejectNeedsFix42() {
    SessionId id = new SessionId("FIX.4.1", "CLIENT", "BROKER");
    SessionPair p = new SessionPair(SessionSettings.initiator(id, 30), SessionSettings.acceptor(id.reverse())).logon();
    assertThatThrownBy(() -> p.broker.session.rejectBusinessMessage(p.now, 2, "D", 3, null, null)).isInstanceOf(UnsupportedOperationException.class);
  }

  private static long at(String isoLocal) {
    return LocalDateTime.parse(isoLocal).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli() * 1_000_000L;
  }

  @Test
  void weekdaysLimitADailySchedule() {
    SessionSchedule s =
        SessionSchedule.daily(LocalTime.of(8, 0), LocalTime.of(17, 0), ZoneId.of("UTC"), EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY));
    assertThat(s.isInSession(at("2026-11-30T09:00:00"))).isTrue(); // Monday
    assertThat(s.isInSession(at("2026-12-01T09:00:00"))).isFalse(); // Tuesday
    assertThat(s.isInSession(at("2026-12-02T09:00:00"))).isTrue(); // Wednesday
    assertThat(s.toString()).isEqualTo("[MONDAY,WEDNESDAY] 08:00 - 17:00 UTC");
  }

  @Test
  void overnightWeekdayWindowBelongsToTheDayItStarts() {
    SessionSchedule s = SessionSchedule.from(Map.of("StartTime", "22:00:00", "EndTime", "06:00:00", "Weekdays", "Sun,Mon,Tue,Wed,Thu"));
    assertThat(s.isInSession(at("2026-12-04T23:00:00"))).isFalse(); // Friday night
    assertThat(s.isInSession(at("2026-12-04T05:00:00"))).isTrue(); // Friday morning: Thursday's window
    assertThat(s.isInSession(at("2026-12-06T23:00:00"))).isTrue(); // Sunday night
  }

  @Test
  void weekdaysAndStartDayDontMix() {
    assertThatThrownBy(() -> SessionSchedule.from(Map.of("StartTime", "08:00", "EndTime", "17:00", "StartDay", "Mon", "EndDay", "Fri", "Weekdays", "Mon")))
        .hasMessageContaining("can't be combined");
  }
}
