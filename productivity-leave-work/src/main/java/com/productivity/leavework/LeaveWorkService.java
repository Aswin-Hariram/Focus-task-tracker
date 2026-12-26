package com.productivity.leavework;

import com.productivity.core.common.BuiltInHolidays;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.service.WorkCalendar;
import com.productivity.task.service.WorkCalendar.Location;
import com.productivity.task.service.WorkCalendar.Reason;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LeaveWorkService {
    private static final String VISIBLE_ACTIONS = "'CREATED', 'STATUS_CHANGED', 'COMPLETED', 'SESSION'";

    public enum Category {
        ANNUAL("Annual Leave"), SICK("Sick Leave"), CASUAL("Casual Leave");

        private final String label;

        Category(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public enum Kind { LEAVE, WFH, OTHER }
    public enum Status { PENDING, LEAVE, WFH, OTHER, REJECTED }
    public enum Decision { LEAVE, WFH, OTHER, REJECTED, DELETE }

    public enum Classification {
        OFFICE("Office", "work-office"),
        WFH_OFFERED("WFH – Offered", "work-home"),
        WFH_TAKEN("WFH – Taken", "work-laptop"),
        LEAVE("Leave", "leave-plane"),
        NON_WORKING("Non-working", "calendar"),
        HOLIDAY("Holiday", "calendar"),
        OTHERS("Other", "work-pin");

        private final String label;
        private final String icon;

        Classification(String label, String icon) {
            this.label = label;
            this.icon = icon;
        }

        public String getLabel() { return label; }
        public String getIcon() { return icon; }
    }

    public record Day(LocalDate date, Classification classification, Reason reason, Category category, String note,
               boolean halfDay, Long requestId, long activity, long visibleUpdates, long seconds, boolean logged) {
        public boolean isWeekend() {
            return classification == Classification.NON_WORKING && (reason == null || reason == Reason.WEEKEND);
        }

        public String workLogLocationLabel() {
            if (isWeekend()) return "-";
            return classification == null ? "Unclassified" : classification.getLabel();
        }
    }
    public record Draft(Kind kind, Category category, LocalDate start, LocalDate end, boolean halfDay, String note) {}
    public record Request(long id, LocalDate created, Draft draft, Status status, double days) {}
    public record Balance(Category category, int entitlement, double remaining) {}
    public record Settings(boolean checkIn, int minimumDays, int annual, int sick, int casual, boolean alternative,
                    String reminderTime, boolean pendingReminder, boolean inactiveReminder) {}

    private final JdbcTemplate jdbc;
    private final WorkCalendar calendar;
    private final TaskTimeLogRepository timeLogs;

    LeaveWorkService(JdbcTemplate jdbc, WorkCalendar calendar, TaskTimeLogRepository timeLogs) {
        this.jdbc = jdbc;
        this.calendar = calendar;
        this.timeLogs = timeLogs;
    }

    Settings settings() {
        return jdbc.queryForObject("""
                select work_check_in, minimum_inactive_days, annual_entitlement, sick_entitlement, casual_entitlement,
                       allow_wfh_alternative, check_in_reminder, pending_leave_reminder, inactive_day_reminder
                from workspace_settings where id = 1
                """, (rs, row) -> new Settings(rs.getBoolean(1), rs.getInt(2), rs.getInt(3), rs.getInt(4),
                rs.getInt(5), rs.getBoolean(6), rs.getString(7), rs.getBoolean(8), rs.getBoolean(9)));
    }

    @Transactional
    public void configure(Settings settings, boolean inactivity, Set<DayOfWeek> weekdays, List<WorkCalendar.Holiday> holidays,
                          Set<Location> locations, Set<Reason> reasons) {
        validate(locations != null && !locations.isEmpty(), "Enable at least one work location.");
        validate(reasons != null && !reasons.isEmpty(), "Enable at least one inactivity reason.");
        validate(!reasons.contains(Reason.WORK) && !reasons.contains(Reason.OFFICE),
                "Choose only inactivity reasons for this setting.");
        validate(settings.minimumDays() >= 1 && settings.minimumDays() <= 365, "Enter 1 to 365 inactive days.");
        for (int entitlement : List.of(settings.annual(), settings.sick(), settings.casual())) {
            validate(entitlement >= 0 && entitlement <= 366, "Enter an entitlement between 0 and 366 days.");
        }
        validate(settings.reminderTime().isEmpty() || settings.reminderTime().matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]"),
                "Enter a valid reminder time.");
        calendar.configure(inactivity, weekdays, holidays);
        jdbc.update("""
                update workspace_settings set work_check_in = ?, minimum_inactive_days = ?,
                annual_entitlement = ?, sick_entitlement = ?, casual_entitlement = ?, allow_wfh_alternative = ?,
                check_in_reminder = ?, pending_leave_reminder = ?, inactive_day_reminder = ?,
                work_location_choices = ?, inactivity_reason_choices = ? where id = 1
                """, settings.checkIn(), settings.minimumDays(), settings.annual(), settings.sick(), settings.casual(),
                settings.alternative(), settings.reminderTime(), settings.pendingReminder(), settings.inactiveReminder(),
                mask(locations), mask(reasons));
    }

    private static int mask(Set<? extends Enum<?>> selections) {
        return selections.stream().mapToInt(value -> 1 << value.ordinal()).sum();
    }

    private record DayActivity(long total, long visible) {}

    Set<LocalDate> holidayDates() {
        var dates = new HashSet<>(BuiltInHolidays.DATES);
        dates.addAll(calendar.holidays());
        return dates;
    }

    List<Day> days(LocalDate start, LocalDate end) {
        var preferences = calendar.preferences();
        var holidays = holidayDates();
        Map<LocalDate, Day> logged = jdbc.query("""
                select work_date, location, reason, leave_category, note, half_day, leave_request_id,
                       active from daily_work_log where work_date between ? and ?
                """, (rs, row) -> {
            var date = rs.getObject(1, LocalDate.class);
            var reason = parse(Reason.class, rs.getString(3));
            var location = parse(Classification.class, rs.getString(2));
            return new Day(date, classify(location, reason), reason, parse(Category.class, rs.getString(4)),
                    rs.getString(5), rs.getBoolean(6), rs.getObject(7, Long.class),
                    (rs.getBoolean(8) ? 1 : 0), 0, 0, reason != null || location != null);
        }, start, end).stream().collect(Collectors.toMap(Day::date, day -> day));
        var sessions = timeLogs.findOverlapping(start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        Map<LocalDate, DayActivity> activity = jdbc.query("""
                select cast(occurred_at as date), count(*),
                       count(case when action <> 'UPDATED' then 1 end) from task_activity
                where occurred_at >= ? and occurred_at < ?
                  and (action in (%s) or action = 'UPDATED')
                group by cast(occurred_at as date)
                """.formatted(VISIBLE_ACTIONS), (rs, row) -> Map.entry(rs.getObject(1, LocalDate.class),
                new DayActivity(rs.getLong(2), rs.getLong(3))),
                start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return start.datesUntil(end.plusDays(1)).map(date -> {
            Day day = logged.getOrDefault(date, new Day(date, null, null, null, "", false, null, 0, 0, 0, false));
            DayActivity dayActivity = activity.getOrDefault(date, new DayActivity(day.activity(), 0));
            Classification classification = day.classification();
            if (classification == null) {
                if (holidays.contains(date)) classification = Classification.HOLIDAY;
                else if (!preferences.worksOn(date.getDayOfWeek())) classification = Classification.NON_WORKING;
            }
            return new Day(date, classification, day.reason(), day.category(), day.note(), day.halfDay(),
                    day.requestId(), dayActivity.total(), dayActivity.visible(),
                    sessions.stream().mapToLong(session -> session.secondsOn(date)).sum(), day.logged());
        }).toList();
    }

    public record DayUpdate(long id, long taskId, String taskName, String categoryName, String categoryColor,
                            Action action, TaskStatus status, TaskStatus previousStatus,
                            LocalDateTime occurredAt, String note, boolean taskAvailable, boolean inTrash) {
        public String actionTitle() {
            return action.getTitle();
        }

        public String actionIcon() {
            return action.getIcon();
        }

        public String summary() {
            if (action == Action.STATUS_CHANGED && status != null) {
                return previousStatus != null
                        ? previousStatus.getLabel() + " → " + status.getLabel()
                        : "Moved to " + status.getLabel();
            }
            return action.getTitle();
        }

        public TaskStatus effectiveStatus() {
            if (status != null) return status;
            return action == Action.COMPLETED ? TaskStatus.COMPLETED : null;
        }

        public String tone() {
            if (action == Action.COMPLETED || status == TaskStatus.COMPLETED) return "COMPLETED";
            if (status == TaskStatus.BLOCKED) return "BLOCKED";
            if (action == Action.STATUS_CHANGED && status == TaskStatus.IN_PROGRESS) return "IN_PROGRESS";
            return action.name();
        }
    }

    List<DayUpdate> dayUpdates(LocalDate date) {
        return jdbc.query("""
                select a.id, a.task_id, a.task_name, a.category_name, a.category_color,
                       a.action, a.status, a.previous_status, a.occurred_at, a.note,
                       exists (select 1 from tasks t where t.id = a.task_id) as task_available,
                       exists (select 1 from deleted_tasks dt where dt.task_id = a.task_id) as in_trash
                from task_activity a
                where a.occurred_at >= ? and a.occurred_at < ? and a.action in (%s)
                order by a.occurred_at desc, a.id desc
                """.formatted(VISIBLE_ACTIONS), (rs, row) -> new DayUpdate(
                rs.getLong("id"),
                rs.getLong("task_id"),
                rs.getString("task_name"),
                rs.getString("category_name"),
                rs.getString("category_color"),
                Action.valueOf(rs.getString("action")),
                parse(TaskStatus.class, rs.getString("status")),
                parse(TaskStatus.class, rs.getString("previous_status")),
                rs.getObject("occurred_at", LocalDateTime.class),
                rs.getString("note"),
                rs.getBoolean("task_available"),
                rs.getBoolean("in_trash")),
                date.atStartOfDay(), date.plusDays(1).atStartOfDay());
    }

    private Classification classify(Classification location, Reason reason) {
        if (location != null || reason == null) return location;
        return switch (reason) {
            case LEAVE, SICK -> Classification.LEAVE;
            case PUBLIC_HOLIDAY -> Classification.HOLIDAY;
            case WEEKEND, BREAK -> Classification.NON_WORKING;
            default -> Classification.OTHERS;
        };
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }

    List<Balance> balances(int year) {
        var settings = settings();
        return List.of(balance(Category.ANNUAL, year, settings.annual()),
                balance(Category.SICK, year, settings.sick()), balance(Category.CASUAL, year, settings.casual()));
    }

    private Balance balance(Category category, int year, int entitlement) {
        Double used = jdbc.queryForObject("""
                select coalesce(sum(case when half_day then 0.5 else 1 end), 0)
                from daily_work_log
                where work_date between ? and ?
                  and location is null and reason in ('LEAVE', 'SICK')
                  and coalesce(leave_category, case reason when 'LEAVE' then 'ANNUAL' when 'SICK' then 'SICK' end) = ?
                """, Double.class, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), category.name());
        return new Balance(category, entitlement, entitlement - used);
    }

    private void checkBalance(Category category, List<LocalDate> dates, boolean halfDay) {
        validate(category != null, "Choose a leave category.");
        var byYear = dates.stream().collect(Collectors.groupingBy(LocalDate::getYear, Collectors.counting()));
        byYear.forEach((year, count) -> {
            Balance balance = balances(year).get(category.ordinal());
            validate(balance.remaining() >= count * (halfDay ? 0.5 : 1),
                    "The " + category.getLabel() + " balance for " + year + " is too low.");
        });
    }

    @Transactional
    public void saveDay(LocalDate day, Classification classification, Reason reason, Category category,
                        boolean halfDay, String note) {
        lockWorkspace();
        dayRow(day);
        Integer managed = jdbc.queryForObject("""
                select count(*) from daily_work_log where work_date = ? and leave_request_id is not null
                """, Integer.class, day);
        validate(managed == 0, "Edit this date through its approved request.");
        clearDay(day);
        if (classification == null) return;
        String cleanNote = note(note, classification == Classification.LEAVE);
        if (classification == Classification.LEAVE) {
            checkBalance(category, List.of(day), halfDay);
            writeDay(day, null, Reason.LEAVE, category, halfDay, cleanNote, null);
        } else if (classification == Classification.HOLIDAY) {
            writeDay(day, null, Reason.PUBLIC_HOLIDAY, null, false, cleanNote, null);
        } else if (classification == Classification.NON_WORKING) {
            validate(reason == Reason.WEEKEND || reason == Reason.BREAK || reason == Reason.PUBLIC_HOLIDAY,
                    "Choose a non-working reason.");
            writeDay(day, null, reason, null, false, cleanNote, null);
        } else {
            writeDay(day, classification.name(), null, null, false, cleanNote, null);
            if (day.equals(LocalDate.now())) {
                jdbc.update("""
                        update daily_work_log set checked_in_at_ms = coalesce(checked_in_at_ms, ?)
                        where work_date = ?
                        """, System.currentTimeMillis(), day);
            }
        }
    }

    List<Request> requests(LocalDate start, LocalDate end) {
        return readRequests("""
                where start_date <= ? and end_date >= ?
                order by requested_on desc, id desc
                """, end, start);
    }

    record SearchMatch(Long requestId, LocalDate date, String type, String status, String note, long total) {}

    static final int SEARCH_PAGE_SIZE = 8;

    List<SearchMatch> search(String query, int page) {
        if (query.isBlank() || query.length() > 500) return List.of();
        return jdbc.query("""
                select request_id, record_date, record_type, status, coalesce(note, '') as note, count(*) over () as total
                from (
                    select id as request_id, start_date as record_date, status, note,
                           case when category is not null then category || ' Leave'
                                when request_type = 'WFH' then 'Work from home'
                                else request_type end as record_type,
                           cast(end_date as varchar) || ' ' || cast(requested_on as varchar) || ' ' ||
                           case when half_day then 'half day' else '' end as details
                    from leave_requests
                    union all
                    select null, work_date, null, note,
                           coalesce(replace(location, '_', ' '), replace(reason, '_', ' '), 'WORK'),
                           concat_ws(' ', leave_category, replace(reason, '_', ' '),
                               case when location in ('WFH_OFFERED', 'WFH_TAKEN') then 'work from home' end,
                               case when half_day then 'half day' end)
                    from daily_work_log
                    where location is not null or reason is not null or note <> ''
                ) records
                where position(? in lower(concat_ws(' ', note, record_type, status, cast(record_date as varchar), details))) > 0
                order by record_date desc, request_id desc
                limit ? offset ?
                """, (rs, row) -> new SearchMatch(rs.getObject("request_id", Long.class),
                rs.getObject("record_date", LocalDate.class), rs.getString("record_type"),
                rs.getString("status"), rs.getString("note"), rs.getLong("total")),
                query.strip().toLowerCase(Locale.ROOT), SEARCH_PAGE_SIZE, (long) page * SEARCH_PAGE_SIZE);
    }

    Map<String, Double> approvedDaysByStatus(LocalDate start, LocalDate end) {
        return jdbc.query("""
                select request.status, sum(case when work_log.half_day then 0.5 else 1 end)
                from daily_work_log work_log join leave_requests request on request.id = work_log.leave_request_id
                where request.status in ('LEAVE', 'WFH', 'OTHER') and work_log.work_date between ? and ?
                group by request.status
                """, (rs, index) -> Map.entry(rs.getString(1), rs.getDouble(2)), start, end)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    boolean hasPendingRequests() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from leave_requests where status = 'PENDING')", Boolean.class));
    }

    private Request request(long id) {
        return readRequests("where id = ?", id).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("This request no longer exists."));
    }

    private List<Request> readRequests(String filter, Object... args) {
        var preferences = calendar.preferences();
        var holidays = holidayDates();
        return jdbc.query("""
                select id, requested_on, request_type, category, start_date, end_date, half_day, note, status,
                       (select count(*) from daily_work_log where leave_request_id = leave_requests.id)
                from leave_requests
                """ + filter, (rs, row) -> {
            Draft draft = new Draft(Kind.valueOf(rs.getString(3)), parse(Category.class, rs.getString(4)),
                    rs.getObject(5, LocalDate.class), rs.getObject(6, LocalDate.class), rs.getBoolean(7), rs.getString(8));
            Status status = Status.valueOf(rs.getString(9));
            long count = switch (status) {
                case LEAVE, WFH, OTHER -> rs.getLong(10);
                default -> draft.start().datesUntil(draft.end().plusDays(1))
                        .filter(date -> preferences.worksOn(date.getDayOfWeek()) && !holidays.contains(date)).count();
            };
            return new Request(rs.getLong(1), rs.getObject(2, LocalDate.class), draft, status,
                    count * (draft.halfDay() ? 0.5 : 1));
        }, args);
    }

    @Transactional
    public void saveRequest(Long id, Draft draft, LocalDate today) {
        lockWorkspace();
        validate(!draft.end().isBefore(draft.start()) && ChronoUnit.DAYS.between(draft.start(), draft.end()) < 366,
                "Choose an ordered date range of up to 366 calendar days.");
        validate(!draft.halfDay() || draft.start().equals(draft.end()), "A half-day request must cover one date.");
        String note = note(draft.note(), true);
        String category = draft.kind() == Kind.LEAVE && draft.category() != null ? draft.category().name() : null;
        Request existing = id == null ? null : request(id);
        Status status = existing == null ? Status.PENDING : existing.status();
        validate(status != Status.REJECTED, "A rejected request cannot be edited.");
        var dates = existing != null && status != Status.PENDING &&
                draft.start().equals(existing.draft().start()) && draft.end().equals(existing.draft().end())
                ? approvedDates(id) : workingDates(draft);
        if (existing != null && status != Status.PENDING) {
            validate(draft.kind() == existing.draft().kind(), "Keep the original request type when editing an approved log.");
            clearRequestDays(id);
        }
        if (draft.kind() == Kind.LEAVE && status != Status.WFH) checkBalance(draft.category(), dates, draft.halfDay());
        if (existing == null) {
            jdbc.update("""
                    insert into leave_requests (requested_on, request_type, category, start_date, end_date, half_day, note, status)
                    values (?, ?, ?, ?, ?, ?, ?, 'PENDING')
                    """, today, draft.kind().name(), category, draft.start(), draft.end(), draft.halfDay(), note);
            return;
        }
        jdbc.update("""
                update leave_requests set request_type = ?, category = ?, start_date = ?, end_date = ?, half_day = ?, note = ?
                where id = ?
                """, draft.kind().name(), category, draft.start(), draft.end(), draft.halfDay(), note, id);
        if (status != Status.PENDING) apply(id, status, draft, dates);
    }

    @Transactional
    public void decide(long id, Decision decision) {
        lockWorkspace();
        Request request = request(id);
        if (decision == Decision.DELETE) {
            clearRequestDays(id);
            jdbc.update("delete from leave_requests where id = ?", id);
            return;
        }
        validate(request.status() != Status.REJECTED, "This request has already been rejected.");
        Draft draft = request.draft();
        Status status = Status.valueOf(decision.name());
        validate(status != Status.REJECTED || request.status() == Status.PENDING,
                "Only a pending request can be rejected.");
        if (status != Status.REJECTED) {
            validate(status.name().equals(draft.kind().name()) ||
                    (status == Status.WFH && draft.kind() == Kind.LEAVE && settings().alternative()),
                    "This approval type is unavailable for the request.");
            var dates = request.status() == Status.PENDING ? workingDates(draft) : approvedDates(id);
            clearRequestDays(id);
            if (status == Status.LEAVE) checkBalance(draft.category(), dates, draft.halfDay());
            apply(id, status, draft, dates);
        }
        jdbc.update("update leave_requests set status = ? where id = ?", status.name(), id);
    }

    @Transactional
    public void rejectPending(List<Long> ids) {
        validate(ids != null && !ids.isEmpty(), "Select at least one pending request.");
        lockWorkspace();
        for (Long id : new java.util.LinkedHashSet<>(ids)) {
            validate(jdbc.update("update leave_requests set status = 'REJECTED' where id = ? and status = 'PENDING'", id)
                    == 1, "One of the selected requests is no longer pending.");
        }
    }

    private List<LocalDate> workingDates(Draft draft) {
        var preferences = calendar.preferences();
        var holidays = holidayDates();
        var dates = draft.start().datesUntil(draft.end().plusDays(1))
                .filter(date -> preferences.worksOn(date.getDayOfWeek()) && !holidays.contains(date)).toList();
        validate(!dates.isEmpty(), "Choose a period that includes a working day.");
        return dates;
    }

    private void apply(long id, Status status, Draft draft, List<LocalDate> dates) {
        for (LocalDate date : dates) {
            dayRow(date);
            Integer conflicts = jdbc.queryForObject("""
                    select count(*) from daily_work_log
                    where work_date = ? and (reason is not null or location is not null or leave_request_id is not null)
                    """, Integer.class, date);
            validate(conflicts == 0, date + " already has a classification. Review it in Overview.");
            switch (status) {
                case LEAVE -> writeDay(date, null, Reason.LEAVE, draft.category(), draft.halfDay(), draft.note().strip(), id);
                case WFH -> writeDay(date, "WFH_TAKEN", null, null, draft.halfDay(), draft.note().strip(), id);
                case OTHER -> writeDay(date, "OTHERS", null, null, draft.halfDay(), draft.note().strip(), id);
                default -> throw new IllegalStateException("Expected an approved request.");
            }
        }
    }

    private List<LocalDate> approvedDates(long id) {
        return jdbc.query("select work_date from daily_work_log where leave_request_id = ? order by work_date",
                (rs, row) -> rs.getObject(1, LocalDate.class), id);
    }

    private void clearRequestDays(long id) {
        jdbc.update("""
                update daily_work_log set location = null, reason = null, leave_category = null,
                half_day = false, note = '', leave_request_id = null where leave_request_id = ?
                """, id);
    }

    private void clearDay(LocalDate date) {
        writeDay(date, null, null, null, false, "", null);
    }

    private void dayRow(LocalDate date) {
        jdbc.update("insert into daily_work_log (work_date) values (?) on conflict do nothing", date);
    }

    private void writeDay(LocalDate date, String location, Reason reason, Category category, boolean halfDay,
                          String note, Long requestId) {
        jdbc.update("""
                update daily_work_log set location = ?, reason = ?, leave_category = ?, half_day = ?,
                note = ?, leave_request_id = ?, remind_on_task_update = false where work_date = ?
                """, location, reason == null ? null : reason.name(), category == null ? null : category.name(),
                halfDay, note, requestId, date);
    }

    private void lockWorkspace() {
        jdbc.queryForObject("select id from workspace_settings where id = 1 for update", Integer.class);
    }

    private static String note(String note, boolean required) {
        String cleaned = note.strip();
        validate(cleaned.length() <= 200 && (!required || !cleaned.isEmpty()),
                required ? "Enter a reason of 1 to 200 characters." : "Enter a note of up to 200 characters.");
        return cleaned;
    }

    private static void validate(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
