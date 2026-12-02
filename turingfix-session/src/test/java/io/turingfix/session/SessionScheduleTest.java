package io.turingfix.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SessionScheduleTest {

  private static final ZoneId UTC = ZoneId.of("UTC");
  private static final ZoneId NY = ZoneId.of("America/New_York");

  private static long at(String isoLocal, ZoneId zone) {
    return LocalDateTime.parse(isoLocal).atZone(zone).toInstant().toEpochMilli() * 1_000_000L;
  }

  @Test
  void dailyWindow() {
    SessionSchedule s = SessionSchedule.daily(LocalTime.of(8, 0), LocalTime.of(17, 0), UTC);
    assertThat(s.isInSession(at("2026-12-01T07:59:59", UTC))).isFalse();
    assertThat(s.isInSession(at("2026-12-01T08:00:00", UTC))).isTrue();
    assertThat(s.isInSession(at("2026-12-01T16:59:59", UTC))).isTrue();
    assertThat(s.isInSession(at("2026-12-01T17:00:00", UTC))).isFalse();
    assertThat(s.isSamePeriod(at("2026-12-01T09:00:00", UTC), at("2026-12-01T16:00:00", UTC))).isTrue();
    assertThat(s.isSamePeriod(at("2026-12-01T09:00:00", UTC), at("2026-12-02T09:00:00", UTC))).isFalse();
  }

  @Test
  void overnightWindowCrossesMidnight() {
    SessionSchedule s = SessionSchedule.daily(LocalTime.of(22, 0), LocalTime.of(6, 0), UTC);
    assertThat(s.isInSession(at("2026-12-01T21:59:00", UTC))).isFalse();
    assertThat(s.isInSession(at("2026-12-01T23:30:00", UTC))).isTrue();
    assertThat(s.isInSession(at("2026-12-02T05:59:00", UTC))).isTrue();
    assertThat(s.isInSession(at("2026-12-02T06:00:00", UTC))).isFalse();
    assertThat(s.isSamePeriod(at("2026-12-01T23:00:00", UTC), at("2026-12-02T05:00:00", UTC))).isTrue();
  }

  @Test
  void fullDayResetsAtStartTime() {
    SessionSchedule s = SessionSchedule.daily(LocalTime.of(17, 5), LocalTime.of(17, 5), NY);
    assertThat(s.isInSession(at("2026-12-01T03:00:00", NY))).isTrue();
    assertThat(s.isSamePeriod(at("2026-12-01T17:04:00", NY), at("2026-12-01T17:06:00", NY))).isFalse();
    assertThat(s.isSamePeriod(at("2026-12-01T17:06:00", NY), at("2026-12-02T17:04:00", NY))).isTrue();
  }

  @Test
  void weeklySessionSundayToFriday() {
    SessionSchedule s = SessionSchedule.weekly(DayOfWeek.SUNDAY, LocalTime.of(17, 0), DayOfWeek.FRIDAY, LocalTime.of(17, 0), NY);
    // 2026-11-29 is a Sunday
    assertThat(s.isInSession(at("2026-11-29T16:59:00", NY))).isFalse();
    assertThat(s.isInSession(at("2026-11-29T17:00:00", NY))).isTrue();
    assertThat(s.isInSession(at("2026-12-02T12:00:00", NY))).isTrue(); // Wednesday
    assertThat(s.isInSession(at("2026-12-04T16:59:00", NY))).isTrue(); // Friday
    assertThat(s.isInSession(at("2026-12-04T17:00:00", NY))).isFalse();
    assertThat(s.isInSession(at("2026-12-05T12:00:00", NY))).isFalse(); // Saturday
    assertThat(s.isSamePeriod(at("2026-11-30T09:00:00", NY), at("2026-12-04T09:00:00", NY))).isTrue();
  }

  @Test
  void fromSettings() {
    SessionSchedule weekly =
        SessionSchedule.from(Map.of("StartTime", "17:00:00", "EndTime", "17:00:00", "StartDay", "Sun", "EndDay", "Friday", "TimeZone", "America/New_York"));
    assertThat(weekly.toString()).isEqualTo("SUNDAY 17:00 - FRIDAY 17:00 America/New_York");
    assertThat(SessionSchedule.from(Map.of("NonStopSession", "Y")).isNonStop()).isTrue();
    assertThat(SessionSchedule.from(Map.of("NonStopSession", "Y")).isInSession(0)).isTrue();
    assertThat(SessionSchedule.from(Map.of("StartTime", "08:00:00", "EndTime", "17:00:00")).toString()).isEqualTo("daily 08:00 - 17:00 UTC");
    assertThatThrownBy(() -> SessionSchedule.from(Map.of("StartTime", "08:00:00"))).hasMessageContaining("required");
    assertThatThrownBy(() -> SessionSchedule.from(Map.of("StartTime", "08:00", "EndTime", "17:00", "StartDay", "Mon"))).hasMessageContaining("go together");
    assertThatThrownBy(() -> SessionSchedule.day("Funday")).hasMessageContaining("not a day");
  }
}
