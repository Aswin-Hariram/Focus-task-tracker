package com.productivity.task.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkCalendar {
    private final JdbcTemplate jdbc;

    public WorkCalendar(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public enum Reason {
        LEAVE("Leave", true),
        WEEKEND("Weekend", true),
        PUBLIC_HOLIDAY("Public holiday", true),
        SICK("Sick / unwell", true),
        TRAVEL("Travel", false),
        BREAK("No work / break", true),
        OFFLINE("Working offline", false),
        OTHER("Other", false),
        WORK("Work", false),
        OFFICE("Office", false);

        private final String label;
        private final boolean nonWorking;

        Reason(String label, boolean nonWorking) {
            this.label = label;
            this.nonWorking = nonWorking;
        }

        public String getLabel() {
            return label;
        }
    }

    public enum Location {
        OFFICE("Office", "Working from the office", "work-office", "primary"),
        WFH_OFFERED("WFH – Offered", "Company-provided WFH", "work-home", "success"),
        WFH_TAKEN("WFH – Taken", "Personally opted for WFH", "work-laptop", "info"),
        OTHERS("Others", "Any other work location", "work-pin", "warning");

        private final String label;
        private final String description;
        private final String icon;
        private final String color;

        Location(String label, String description, String icon, String color) {
            this.label = label;
            this.description = description;
            this.icon = icon;
            this.color = color;
        }

        public String getLabel() { return label; }
        public String getDescription() { return description; }
        public String getIcon() { return icon; }
        public String getColor() { return color; }
    }

    public record CheckIn(LocalDate date, Location location, String note) {}

    public record CheckInReminder(String time, boolean eligible, boolean due) {}

    public record Day(LocalDate date, Reason reason, boolean confirmed) {}

    public record Preferences(boolean enabled, int workingDays, LocalDate snoozedOn) {
        public boolean worksOn(DayOfWeek day) {
            return (workingDays & (1 << (day.getValue() - 1))) != 0;
        }
    }

    public Preferences preferences() {
        return jdbc.queryForObject("""
                select inactivity_reminders, working_days, inactivity_snoozed_on
                from workspace_settings where id = 1
                """, (rs, row) -> new Preferences(rs.getBoolean(1), rs.getInt(2), rs.getObject(3, LocalDate.class)));
    }

    public List<Location> locationChoices() {
        int mask = jdbc.queryForObject("select work_location_choices from workspace_settings where id = 1", Integer.class);
        return choices(Location.values(), mask);
    }

    public List<Reason> inactivityChoices() {
        int mask = jdbc.queryForObject("select inactivity_reason_choices from workspace_settings where id = 1", Integer.class);
        return choices(Reason.values(), mask);
    }

    public List<Reason> reminderChoices() {
        var reasons = new java.util.ArrayList<Reason>();
        reasons.add(Reason.OFFICE);
        reasons.addAll(inactivityChoices());
        return List.copyOf(reasons);
    }

    private static <E extends Enum<E>> List<E> choices(E[] values, int mask) {
        return Arrays.stream(values).filter(value -> (mask & (1 << value.ordinal())) != 0).toList();
    }

    @Transactional(readOnly = true)
    public List<Day> pending(LocalDate today) {
        Preferences prefs = preferences();
        if (!prefs.enabled() || today.equals(prefs.snoozedOn())) {
            return List.of();
        }

        LocalDate lastWorked = jdbc.queryForObject("select max(work_date) from work_activity_dates where work_date < ?",
                (rs, row) -> rs.getObject(1, LocalDate.class), today);
        if (lastWorked == null || lastWorked.equals(today.minusDays(1))) {
            return List.of();
        }

        LocalDate first = lastWorked.plusDays(1);
        LocalDate last = today.minusDays(1);
        Map<LocalDate, Day> classified = calendar(first, last);
        Map<LocalDate, CheckIn> located = locations(first, last);
        List<Reason> reasons = inactivityChoices();
        List<Day> missing = first.datesUntil(today)
                .filter(date -> !classified.containsKey(date) || !classified.get(date).confirmed())
                .filter(date -> !located.containsKey(date))
                .map(date -> {
                    Day known = classified.get(date);
                    Reason suggestion = known != null ? known.reason()
                            : prefs.worksOn(date.getDayOfWeek()) ? null : Reason.WEEKEND;
                    return new Day(date, reasons.contains(suggestion) ? suggestion : null, false);
                })
                .toList();
        int minimum = jdbc.queryForObject("select minimum_inactive_days from workspace_settings where id = 1", Integer.class);
        return missing.size() >= minimum ? missing : List.of();
    }

    public Map<LocalDate, Day> calendar(LocalDate start, LocalDate end) {
        Map<LocalDate, Day> days = new LinkedHashMap<>();
        dates("""
                select holiday.work_date from work_holidays holiday
                where not holiday.optional and holiday.work_date between ? and ?
                  and not exists (
                      select 1 from daily_work_log log where log.work_date = holiday.work_date and log.location is not null
                  )
                """, start, end)
                .forEach(date -> days.put(date, new Day(date, Reason.PUBLIC_HOLIDAY, false)));
        jdbc.query("""
                select work_date, reason from daily_work_log where reason is not null and work_date between ? and ? order by work_date desc
                """, rs -> {
            LocalDate date = rs.getObject(1, LocalDate.class);
            days.put(date, new Day(date, Reason.valueOf(rs.getString(2)), true));
        }, start, end);
        return days;
    }

    public List<Day> history() {
        return jdbc.query("select work_date, reason from daily_work_log where reason is not null order by work_date desc",
                (rs, row) -> new Day(rs.getObject(1, LocalDate.class), Reason.valueOf(rs.getString(2)), true));
    }

    public record Holiday(LocalDate date, boolean optional, String reason) {
        public String entry() {
            if (!optional && reason.isEmpty()) return date.toString();
            return date + " | " + (optional ? "Optional" : "Company") + " | " + reason;
        }
    }

    public List<Holiday> holidayDetails() {
        return jdbc.query("select work_date, optional, reason from work_holidays order by work_date",
                (rs, row) -> new Holiday(rs.getObject(1, LocalDate.class), rs.getBoolean(2), rs.getString(3)));
    }

    public List<LocalDate> holidays() {
        return dates("select work_date from work_holidays where not optional order by work_date");
    }

    public Set<LocalDate> excludedDays(LocalDate start, LocalDate end) {
        return jdbc.query("""
                select classified.work_date, classified.reason from daily_work_log classified
                where classified.reason is not null and not classified.half_day and classified.work_date between ? and ?
                  and not exists (select 1 from work_activity_dates worked where worked.work_date = classified.work_date)
                """, (rs, row) -> new Day(rs.getObject(1, LocalDate.class), Reason.valueOf(rs.getString(2)), true),
                start, end).stream()
                .filter(day -> day.reason().nonWorking)
                .map(Day::date)
                .collect(Collectors.toSet());
    }

    @Transactional
    public void savePending(Map<LocalDate, Reason> reasons, LocalDate today) {
        lockPreferences();
        Set<LocalDate> pendingDates = pending(today).stream().map(Day::date).collect(Collectors.toSet());
        List<Reason> available = reminderChoices();
        if (!available.containsAll(reasons.values())) {
            throw new IllegalArgumentException("Choose a configured inactivity reason for each date.");
        }
        reasons.forEach((date, reason) -> {
            if (pendingDates.contains(date)) {
                writeReason(date, reason);
            }
        });
    }

    @Transactional
    public void saveReason(LocalDate day, Reason reason, LocalDate today) {
        if (!day.isBefore(today)) {
            throw new IllegalArgumentException("Choose a completed calendar day.");
        }
        lockPreferences();
        writeReason(day, reason);
    }

    private void writeReason(LocalDate day, Reason reason) {
        jdbc.update("insert into daily_work_log (work_date) values (?) on conflict do nothing", day);
        if (jdbc.update("""
                update daily_work_log set reason = ?, location = ?, leave_category = null, half_day = false,
                                          remind_on_task_update = false
                where work_date = ? and leave_request_id is null
                """, reason == Reason.OFFICE ? null : reason.name(),
                reason == Reason.OFFICE ? Location.OFFICE.name() : null, day) == 0) {
            throw new IllegalArgumentException("Edit this day through its approved request.");
        }
    }

    public void snooze(LocalDate today) {
        jdbc.update("update workspace_settings set inactivity_snoozed_on = ? where id = 1", today);
    }

    @Transactional
    public void configure(boolean enabled, Set<DayOfWeek> workingDays, Set<LocalDate> holidays) {
        var existing = holidayDetails().stream().collect(Collectors.toMap(Holiday::date, holiday -> holiday));
        var details = holidays.stream()
                .map(date -> existing.getOrDefault(date, new Holiday(date, false, "")))
                .collect(Collectors.toCollection(java.util.ArrayList::new));
        existing.values().stream().filter(holiday -> holiday.optional() && !holidays.contains(holiday.date()))
                .forEach(details::add);
        configure(enabled, workingDays, details);
    }

    @Transactional
    public void configure(boolean enabled, Set<DayOfWeek> workingDays, List<Holiday> holidays) {
        int mask = workingDays.stream().mapToInt(day -> 1 << (day.getValue() - 1)).sum();
        jdbc.update("update workspace_settings set inactivity_reminders = ?, working_days = ? where id = 1",
                enabled, mask);
        jdbc.update("delete from work_holidays");
        jdbc.batchUpdate("insert into work_holidays (work_date, optional, reason) values (?, ?, ?)",
                holidays.stream().map(day -> new Object[] {day.date(), day.optional(), day.reason()}).toList());
    }

    public CheckInReminder checkInReminder(LocalDate today, LocalTime now) {
        String reminder = jdbc.queryForObject("select check_in_reminder from workspace_settings where id = 1", String.class);
        if (reminder == null || reminder.isEmpty()) {
            return new CheckInReminder("", false, false);
        }
        Preferences prefs = preferences();
        boolean eligible = prefs.worksOn(today.getDayOfWeek()) && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                       select 1 from workspace_settings
                       where id = 1 and check_in_skipped_on is distinct from ?
                   )
                   and not exists (select 1 from work_holidays where not optional and work_date = ?)
                   and not exists (
                       select 1 from daily_work_log
                       where work_date = ?
                         and (location is not null or reason is not null or leave_request_id is not null)
                   )
                """, Boolean.class, today, today, today));
        boolean due = eligible && !now.isBefore(LocalTime.parse(reminder));
        return new CheckInReminder(reminder, eligible, due);
    }

    public boolean claimCheckIn(LocalDate today, boolean afterTaskUpdate) {
        return jdbc.update("""
                update daily_work_log set prompted_revision = activity_revision
                where work_date = ? and location is null and leave_request_id is null
                  and (reason is null or reason = 'WEEKEND')
                  and not exists (select 1 from work_holidays where not optional and work_date = ?)
                  and (activity_revision > prompted_revision or (? and remind_on_task_update))
                  and exists (
                      select 1 from workspace_settings
                      where id = 1 and work_check_in and check_in_skipped_on is distinct from ?
                  )
                """, today, today, afterTaskUpdate, today) == 1;
    }

    public void skipLocationCheckInPrompts(LocalDate today) {
        jdbc.update("update workspace_settings set check_in_skipped_on = ? where id = 1", today);
    }

    @Transactional
    public void deferLocationCheckIn(LocalDate today) {
        jdbc.update("insert into daily_work_log (work_date) values (?) on conflict do nothing", today);
        jdbc.update("""
                update daily_work_log set remind_on_task_update = true
                where work_date = ? and location is null and leave_request_id is null
                  and (reason is null or reason = 'WEEKEND')
                """, today);
    }

    public Map<LocalDate, CheckIn> locations(LocalDate start, LocalDate end) {
        Map<LocalDate, CheckIn> result = new LinkedHashMap<>();
        jdbc.query("""
                select work_date, location, note from daily_work_log
                where location is not null and work_date between ? and ? order by work_date desc
                """, rs -> {
            LocalDate date = rs.getObject(1, LocalDate.class);
            result.put(date, new CheckIn(date, Location.valueOf(rs.getString(2)), rs.getString(3)));
        }, start, end);
        return result;
    }

    public boolean checkInRequiresWorkOverride(LocalDate day) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select not exists (
                    select 1 from daily_work_log
                    where work_date = ? and (location is not null or leave_request_id is not null)
                ) and (
                    exists (select 1 from work_holidays where not optional and work_date = ?)
                    or exists (
                        select 1 from daily_work_log
                        where work_date = ? and reason in ('PUBLIC_HOLIDAY', 'LEAVE', 'SICK')
                    )
                )
                """, Boolean.class, day, day, day));
    }

    @Transactional
    public void saveLocation(LocalDate day, Location location, String note, LocalDate today,
                             boolean editHistory, boolean workOverride) {
        if (day.isAfter(today) || (!editHistory && !day.equals(today)) || note.length() > 200) {
            throw new IllegalArgumentException("Choose a valid work date and enter up to 200 characters.");
        }
        lockPreferences();
        if (!editHistory && !locationChoices().contains(location)) {
            throw new IllegalArgumentException("Choose a configured work location.");
        }
        if (editHistory) {
            if (jdbc.update("update daily_work_log set location = ?, note = ? where work_date = ? and location is not null and leave_request_id is null",
                    location.name(), note.strip(), day) == 0) {
                throw new IllegalArgumentException("No work location was recorded for that date.");
            }
            return;
        }
        jdbc.update("insert into daily_work_log (work_date) values (?) on conflict do nothing", day);
        if (jdbc.update("""
                update daily_work_log set location = ?, note = ?, reason = null, leave_category = null, half_day = false,
                                          remind_on_task_update = false,
                                          checked_in_at_ms = coalesce(checked_in_at_ms, ?)
                where work_date = ? and leave_request_id is null
                  and (reason is null or reason = 'WEEKEND' or (? and reason in ('PUBLIC_HOLIDAY', 'LEAVE', 'SICK')))
                  and (location is not null or ? or not exists (
                      select 1 from work_holidays where not optional and work_date = ?
                  ))
                """, location.name(), note.strip(), System.currentTimeMillis(), day, workOverride, workOverride, day) == 0) {
            throw new IllegalArgumentException("This day is a public holiday or has a leave request or absence classification. Review it in Leave and Work Management.");
        }
    }

    public record Attendance(long checkedInAt, Long checkedOutAt, long workedMs) {
        public Attendance(long checkedInAt, Long checkedOutAt) {
            this(checkedInAt, checkedOutAt,
                    checkedOutAt == null ? 0L : Math.max(0L, checkedOutAt - checkedInAt));
        }

        public String duration() {
            if (checkedOutAt == null) {
                return workedMs > 0 ? formatDuration(workedMs) + " · Checked in" : "Checked in";
            }
            long totalMs = workedMs > 0 ? workedMs : Math.max(0L, checkedOutAt - checkedInAt);
            return formatDuration(totalMs);
        }

        private static String formatDuration(long ms) {
            long minutes = Math.max(0L, ms) / 60_000;
            return minutes < 1 ? "<1 min" : "%dh %02dm".formatted(minutes / 60, minutes % 60);
        }
    }

    public record CheckOutStatus(boolean canCheckOut, boolean canReCheckIn, boolean reminderDue, long autoCheckOutAtMs) {}

    public Map<LocalDate, Attendance> attendance(LocalDate start, LocalDate end) {
        return jdbc.query("""
                select work_date, checked_in_at_ms, checked_out_at_ms, worked_ms from daily_work_log
                where work_date between ? and ? and checked_in_at_ms is not null
                """, (rs, row) -> Map.entry(rs.getObject(1, LocalDate.class),
                new Attendance(rs.getLong(2), rs.getObject(3, Long.class), rs.getLong(4))), start, end)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public boolean checkOut(LocalDate today) {
        long now = System.currentTimeMillis();
        return jdbc.update("""
                update daily_work_log
                set worked_ms = worked_ms + greatest(0, ? - checked_in_at_ms),
                    checked_out_at_ms = ?
                where work_date = ? and checked_in_at_ms is not null and checked_out_at_ms is null
                """, now, now, today) == 1;
    }

    public boolean reCheckIn(LocalDate today) {
        long now = System.currentTimeMillis();
        return jdbc.update("""
                update daily_work_log
                set checked_in_at_ms = ?,
                    checked_out_at_ms = null,
                    checkout_snoozed_on = null
                where work_date = ? and checked_in_at_ms is not null and checked_out_at_ms is not null
                """, now, today) == 1;
    }

    public void snoozeCheckOutReminder(LocalDate today) {
        jdbc.update("""
                update daily_work_log set checkout_snoozed_on = ?
                where work_date = ? and checked_in_at_ms is not null and checked_out_at_ms is null
                """, today, today);
    }

    public int autoCheckOutOverdue(LocalDate today, LocalTime now, java.time.ZoneId zone) {
        String dateFilter = !now.isBefore(LocalTime.of(21, 5)) ? "work_date <= ?" : "work_date < ?";
        List<Map.Entry<LocalDate, Long>> openRows = jdbc.query("""
                select work_date, checked_in_at_ms from daily_work_log
                where checked_in_at_ms is not null
                  and checked_out_at_ms is null
                  and checkout_snoozed_on is distinct from work_date
                  and\s""" + dateFilter,
                (rs, row) -> Map.entry(rs.getObject(1, LocalDate.class), rs.getLong(2)), today);
        int updated = 0;
        for (var entry : openRows) {
            LocalDate day = entry.getKey();
            long checkedInAt = entry.getValue();
            long cutoffMs = day.atTime(21, 5).atZone(zone).toInstant().toEpochMilli();
            if (day.equals(today) && checkedInAt >= cutoffMs) {
                continue;
            }
            long closeAt = Math.max(checkedInAt, cutoffMs);
            updated += jdbc.update("""
                    update daily_work_log
                    set worked_ms = worked_ms + greatest(0, ? - checked_in_at_ms),
                        checked_out_at_ms = ?
                    where work_date = ? and checked_in_at_ms is not null and checked_out_at_ms is null
                    """, closeAt, closeAt, day);
        }
        return updated;
    }

    public CheckOutStatus checkOutStatus(LocalDate today, LocalTime now, java.time.ZoneId zone) {
        List<CheckOutStatus> rows = jdbc.query("""
                select checked_out_at_ms, checkout_snoozed_on from daily_work_log
                where work_date = ? and checked_in_at_ms is not null
                """, (rs, row) -> {
            Long checkedOutAt = rs.getObject(1, Long.class);
            LocalDate snoozedOn = rs.getObject(2, LocalDate.class);
            boolean canCheckOut = checkedOutAt == null;
            boolean canReCheckIn = checkedOutAt != null;
            boolean reminderDue = canCheckOut
                    && !today.equals(snoozedOn)
                    && !now.isBefore(LocalTime.of(21, 0))
                    && now.isBefore(LocalTime.of(21, 5));
            long autoMs = today.atTime(21, 5).atZone(zone).toInstant().toEpochMilli();
            return new CheckOutStatus(canCheckOut, canReCheckIn, reminderDue, autoMs);
        }, today);
        return rows.isEmpty()
                ? new CheckOutStatus(false, false, false, today.atTime(21, 5).atZone(zone).toInstant().toEpochMilli())
                : rows.get(0);
    }

    public Map<String, Long> monthlyCounts(LocalDate month) {
        LocalDate start = month.withDayOfMonth(1);
        LocalDate end = start.plusMonths(1).minusDays(1);
        Map<String, Long> counts = new LinkedHashMap<>();
        var located = locations(start, end);
        for (Location choice : Location.values()) {
            counts.put(choice.getLabel(), located.values().stream().filter(day -> day.location() == choice).count());
        }
        var days = calendar(start, end).values();
        counts.put("Leave", days.stream().filter(day -> day.reason() == Reason.LEAVE).count());
        counts.put("Holidays", days.stream()
                .filter(day -> day.reason() == Reason.PUBLIC_HOLIDAY && !located.containsKey(day.date()))
                .count());
        return counts;
    }

    private void lockPreferences() {
        jdbc.queryForObject("select id from workspace_settings where id = 1 for update", Integer.class);
    }

    private List<LocalDate> dates(String sql, Object... args) {
        return jdbc.query(sql, (rs, row) -> rs.getObject(1, LocalDate.class), args);
    }
}
