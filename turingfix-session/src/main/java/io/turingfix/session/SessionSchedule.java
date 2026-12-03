package io.turingfix.session;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.Map;

/**
 * When a session is supposed to be up. Same settings as QuickFIX/J:
 *
 * <ul>
 *   <li>{@code StartTime} / {@code EndTime} (HH:mm:ss) - a daily session; the window may cross
 *       midnight (22:00 to 06:00).
 *   <li>plus {@code StartDay} / {@code EndDay} (Monday, Mon, ...) - a weekly session that runs
 *       from StartDay StartTime to EndDay EndTime.
 *   <li>{@code Weekdays} (Mon,Tue,...) - a daily session that only runs on those days; a window
 *       crossing midnight belongs to the day it starts on.
 *   <li>{@code TimeZone} - for the times above, default UTC.
 *   <li>{@code NonStopSession=Y} - always up, never reset by the schedule.
 * </ul>
 *
 * The engine asks {@link #isInSession(long)} once a second; when a session's period ends it logs
 * out and, at the start of the next one, resets sequence numbers ({@link #isSamePeriod}).
 * Not on the hot path, so it uses java.time freely.
 */
public final class SessionSchedule {

  private final boolean nonStop;
  private final LocalTime start;
  private final LocalTime end;
  private final DayOfWeek startDay; // null for daily sessions
  private final DayOfWeek endDay;
  private final ZoneId zone;
  private final Set<DayOfWeek> weekdays; // daily sessions only; every day when null

  private SessionSchedule(
      boolean nonStop, LocalTime start, LocalTime end, DayOfWeek startDay, DayOfWeek endDay, ZoneId zone, Set<DayOfWeek> weekdays) {
    this.nonStop = nonStop;
    this.start = start;
    this.end = end;
    this.startDay = startDay;
    this.endDay = endDay;
    this.zone = zone;
    this.weekdays = weekdays == null ? null : EnumSet.copyOf(weekdays);
  }

  public static SessionSchedule nonStop() {
    return new SessionSchedule(true, LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, null, null, ZoneId.of("UTC"), null);
  }

  public static SessionSchedule daily(LocalTime start, LocalTime end, ZoneId zone) {
    return new SessionSchedule(false, start, end, null, null, zone, null);
  }

  /** A daily window that only opens on the given days. */
  public static SessionSchedule daily(LocalTime start, LocalTime end, ZoneId zone, Set<DayOfWeek> days) {
    if (days.isEmpty()) {
      throw new IllegalArgumentException("Weekdays must name at least one day");
    }
    return new SessionSchedule(false, start, end, null, null, zone, days);
  }

  public static SessionSchedule weekly(DayOfWeek startDay, LocalTime start, DayOfWeek endDay, LocalTime end, ZoneId zone) {
    return new SessionSchedule(false, start, end, startDay, endDay, zone, null);
  }

  public static SessionSchedule from(Map<String, String> s) {
    if ("Y".equalsIgnoreCase(s.getOrDefault("NonStopSession", "N"))) {
      return nonStop();
    }
    String st = s.get("StartTime");
    String et = s.get("EndTime");
    if (st == null || et == null) {
      throw new IllegalArgumentException("StartTime and EndTime are required unless NonStopSession=Y");
    }
    ZoneId zone = ZoneId.of(s.getOrDefault("TimeZone", "UTC").trim());
    LocalTime start = LocalTime.parse(st.trim());
    LocalTime end = LocalTime.parse(et.trim());
    String sd = s.get("StartDay");
    String ed = s.get("EndDay");
    if ((sd == null) != (ed == null)) {
      throw new IllegalArgumentException("StartDay and EndDay go together");
    }
    String wd = s.get("Weekdays");
    if (wd != null && sd != null) {
      throw new IllegalArgumentException("Weekdays can't be combined with StartDay/EndDay");
    }
    if (wd != null) {
      Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
      for (String d : wd.split(",")) {
        days.add(day(d));
      }
      return daily(start, end, zone, days);
    }
    if (sd == null) {
      return daily(start, end, zone);
    }
    return weekly(day(sd), start, day(ed), end, zone);
  }

  static DayOfWeek day(String text) {
    String t = text.trim().toLowerCase(Locale.ROOT);
    for (DayOfWeek d : DayOfWeek.values()) {
      String full = d.getDisplayName(TextStyle.FULL, Locale.ENGLISH).toLowerCase(Locale.ROOT);
      if (full.equals(t) || (t.length() >= 3 && full.startsWith(t))) {
        return d;
      }
    }
    throw new IllegalArgumentException("not a day of the week: " + text);
  }

  public boolean isNonStop() {
    return nonStop;
  }

  /** Is the session meant to be up at this moment (epoch nanos)? */
  public boolean isInSession(long epochNanos) {
    return nonStop || periodStart(epochNanos) != null;
  }

  /**
   * True if both moments fall in the same session period - i.e. no scheduled reset happened in
   * between. False if either is outside a period.
   */
  public boolean isSamePeriod(long epochNanosA, long epochNanosB) {
    if (nonStop) {
      return true;
    }
    ZonedDateTime a = periodStart(epochNanosA);
    ZonedDateTime b = periodStart(epochNanosB);
    return a != null && a.equals(b);
  }

  /** Start of the period containing this moment, or null when outside every period. */
  ZonedDateTime periodStart(long epochNanos) {
    ZonedDateTime t = Instant.ofEpochSecond(0, epochNanos).atZone(zone);
    if (startDay == null) {
      ZonedDateTime s = dailyStart(t);
      return s == null || weekdays == null || weekdays.contains(DayOfWeek.from(s.toInstant().atZone(ZoneOffset.UTC))) ? s : null;
    }
    return weeklyStart(t);
  }

  private ZonedDateTime dailyStart(ZonedDateTime t) {
    LocalTime now = t.toLocalTime();
    LocalDate today = t.toLocalDate();
    if (!start.isAfter(end)) {
      // same-day window, e.g. 08:00-17:00 (start == end means a full day)
      if (start.equals(end)) {
        return now.isBefore(start) ? today.minusDays(1).atTime(start).atZone(zone) : today.atTime(start).atZone(zone);
      }
      return !now.isBefore(start) && now.isBefore(end) ? today.atTime(start).atZone(zone) : null;
    }
    // overnight window, e.g. 22:00-06:00
    if (!now.isBefore(start)) {
      return today.atTime(start).atZone(zone);
    }
    if (now.isBefore(end)) {
      return today.minusDays(1).atTime(start).atZone(zone);
    }
    return null;
  }

  private ZonedDateTime weeklyStart(ZonedDateTime t) {
    // walk back to the most recent StartDay/StartTime, then check we haven't passed EndDay/EndTime
    LocalDate date = t.toLocalDate();
    for (int back = 0; back <= 7; back++) {
      LocalDate d = date.minusDays(back);
      if (d.getDayOfWeek() != startDay) {
        continue;
      }
      ZonedDateTime s = d.atTime(start).atZone(zone);
      if (s.isAfter(t)) {
        continue; // this week's start is still ahead
      }
      int span = Math.floorMod(endDay.getValue() - startDay.getValue(), 7);
      ZonedDateTime e = d.plusDays(span).atTime(end).atZone(zone);
      if (!e.isAfter(s)) {
        e = e.plusDays(7); // StartDay == EndDay with an end before the start: a full week
      }
      return t.isBefore(e) ? s : null;
    }
    return null;
  }

  @Override
  public String toString() {
    if (nonStop) {
      return "non-stop";
    }
    String days = weekdays == null ? "daily " : weekdays.toString().replace(" ", "") + " ";
    return (startDay == null ? days : startDay + " ") + start + " - " + (endDay == null ? "" : endDay + " ") + end + " " + zone;
  }
}
