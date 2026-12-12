package com.productivity.analytics.service;

import com.productivity.category.entity.CategoryIcon;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TimerDailySeconds;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.service.WorkCalendar;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActivityAnalyticsService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final List<String> CATEGORY_COLORS = List.of("#2276f5", "#9858e9", "#18a967", "#e0a421", "#7d8ca5");
    private static final List<String> WEEKDAYS = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");
    private static final List<String> SESSION_RANGES = List.of("< 5 min", "5–<15 min", "15–<30 min", "30–60 min", "> 60 min");
    private static final List<String> SESSION_COLORS = List.of("#3582f5", "#91bafe", "#a97af2", "#4ecb82", "#efbd58");
    private static final DateTimeFormatter SESSION_END = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH);
    private static final List<Map.Entry<String, String>> STATUS_COLORS = List.of(
            Map.entry(TaskStatus.YET_TO_START.getLabel(), "#a0adc0"),
            Map.entry(TaskStatus.IN_PROGRESS.getLabel(), "#4989f5"),
            Map.entry(TaskStatus.COMPLETED.getLabel(), "#27bc66"),
            Map.entry(Action.DELETED.getLabel(), "#da6371"),
            Map.entry(TaskStatus.BLOCKED.getLabel(), "#a074e8"));
    private final TaskActivityRepository activity;
    private final TaskTimeLogRepository logs;

    @Autowired
    private WorkCalendar workCalendar;

    public ActivityAnalyticsService(TaskActivityRepository activity, TaskTimeLogRepository logs) {
        this.activity = activity;
        this.logs = logs;
    }

    @Transactional(readOnly = true)
    public ActivityReport report(LocalDate start, LocalDate end, LocalDate previousStart) {
        var events = TaskActivity.deduplicate(activity.search("", null, previousStart.atStartOfDay(), end.plusDays(1).atStartOfDay()));
        var current = events.stream().filter(event -> !event.getOccurredAt().toLocalDate().isBefore(start)).toList();
        var previous = events.stream().filter(event -> event.getOccurredAt().toLocalDate().isBefore(start)).toList();
        var sessions = logs.findOverlapping(previousStart.atStartOfDay(), end.plusDays(1).atStartOfDay()).stream()
                .sorted(Comparator.comparing(TaskTimeLog::getEndedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(TaskTimeLog::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        var sessionTimes = sessions.stream().map(TaskTimeLog::getEndedAt)
                .filter(time -> inRange(time.toLocalDate(), previousStart, end)).toList();
        var currentSessionTimes = sessionTimes.stream()
                .filter(time -> !time.toLocalDate().isBefore(start)).toList();
        var secondsByDay = new HashMap<LocalDate, Long>();
        var secondsByCategory = new HashMap<String, Long>();
        var previousByCategory = new HashMap<String, Long>();
        var categoryIcons = new HashMap<String, String>();
        var categoryDays = new HashMap<String, Map<LocalDate, Long>>();
        var recent = new ArrayList<Session>();
        for (TaskTimeLog log : sessions) {
            var category = log.getTask().getCategory();
            String name = category == null ? "Uncategorized" : category.getName();
            categoryIcons.put(name, category == null ? CategoryIcon.TAG.getKey() : category.getIconKey());
            long periodSeconds = 0;
            for (var daily : dailySeconds(log).entrySet()) {
                LocalDate day = daily.getKey();
                long seconds = daily.getValue();
                if (seconds <= 0 || !inRange(day, previousStart, end)) continue;
                secondsByDay.merge(day, seconds, Long::sum);
                if (day.isBefore(start)) {
                    previousByCategory.merge(name, seconds, Long::sum);
                } else {
                    periodSeconds += seconds;
                    categoryDays.computeIfAbsent(name, key -> new HashMap<>()).merge(day, seconds, Long::sum);
                }
            }
            if (periodSeconds > 0) {
                secondsByCategory.merge(name, periodSeconds, Long::sum);
                recent.add(new Session(log.getTask().getId(), log.getTask().getName(), name,
                        log.getEndedAt().format(SESSION_END),
                        duration(log.getDurationSeconds())));
            }
        }

        var activityByDay = new HashMap<LocalDate, Long>();
        var latestStatuses = new HashMap<Long, String>();
        var heat = new int[7][24];
        List<LocalDateTime> activityTimes = Stream.concat(current.stream().map(TaskActivity::getOccurredAt),
                currentSessionTimes.stream()).toList();
        for (LocalDateTime time : activityTimes) {
            activityByDay.merge(time.toLocalDate(), 1L, Long::sum);
            heat[time.getDayOfWeek().getValue() - 1][time.getHour()]++;
        }
        for (TaskActivity event : current) {
            if (event.getAction() == Action.DELETED) {
                latestStatuses.putIfAbsent(event.getTaskId(), Action.DELETED.getLabel());
            } else if (event.getStatus() != null) {
                latestStatuses.putIfAbsent(event.getTaskId(), event.getStatus().getLabel());
            }
        }

        var points = new ArrayList<Point>();
        long worked = 0;
        int activeDays = 0;
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            long seconds = secondsByDay.getOrDefault(day, 0L);
            worked += seconds;
            if (seconds > 0) activeDays++;
            points.add(new Point(DAY.format(day), activityByDay.getOrDefault(day, 0L), seconds));
        }
        long previousWorked = secondsByDay.entrySet().stream()
                .filter(entry -> entry.getKey().isBefore(start)).mapToLong(Map.Entry::getValue).sum();

        var statuses = new ArrayList<StatusSlice>();
        var stops = new ArrayList<String>();
        long cumulative = 0;
        for (var status : STATUS_COLORS) {
            String label = status.getKey();
            String color = status.getValue();
            long count = latestStatuses.values().stream().filter(label::equals).count();
            statuses.add(new StatusSlice(label, count, percent(count, latestStatuses.size()), color));
            if (count > 0) {
                double lower = cumulative * 100.0 / latestStatuses.size();
                cumulative += count;
                double upper = cumulative * 100.0 / latestStatuses.size();
                stops.add(color + " " + lower + "% " + upper + "%");
            }
        }

        long totalSeconds = worked;
        var categories = secondsByCategory.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(entry -> new CategoryTime(entry.getKey(), summaryDuration(entry.getValue()), percent(entry.getValue(), totalSeconds),
                        categoryIcons.get(entry.getKey())))
                .toList();
        long completed = completionCount(current);
        long excludedDays = workCalendar == null ? 0 : workCalendar.excludedDays(start, end).stream()
                .filter(day -> secondsByDay.getOrDefault(day, 0L) == 0 && activityByDay.getOrDefault(day, 0L) == 0)
                .count();
        long previousActivity = previous.size() + sessionTimes.size() - currentSessionTimes.size();
        return new ActivityReport(completed, activityTimes.size(), summaryDuration(worked), worked, activeDays,
                ChronoUnit.DAYS.between(start, end) + 1 - excludedDays, change(completed, completionCount(previous)),
                change(activityTimes.size(), previousActivity), change(worked, previousWorked), points, heatmap(heat, "activities"),
                latestStatuses.size(), statuses, String.join(", ", stops), categories, recent.size(),
                recent.stream().limit(25).toList(),
                sessionAnalytics(start, end, previousStart, sessions, secondsByDay),
                categoryAnalytics(start, end, totalSeconds, secondsByCategory, previousByCategory, categoryIcons, categoryDays));
    }

    private static CategoryAnalytics categoryAnalytics(LocalDate start, LocalDate end, long total,
                                                       Map<String, Long> current, Map<String, Long> previous,
                                                       Map<String, String> icons, Map<String, Map<LocalDate, Long>> categoryDays) {
        var names = Stream.concat(current.keySet().stream(), previous.keySet().stream()).distinct()
                .sorted(Comparator.<String>comparingLong(name -> current.getOrDefault(name, 0L)).reversed()
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
        var comparisons = new ArrayList<CategoryComparison>();
        var focus = new ArrayList<CategoryFocus>();
        var stops = new ArrayList<String>();
        long cumulative = 0;
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index);
            String color = CATEGORY_COLORS.get(index % CATEGORY_COLORS.size());
            String icon = icons.get(name);
            long seconds = current.getOrDefault(name, 0L);
            long prior = previous.getOrDefault(name, 0L);
            comparisons.add(new CategoryComparison(name, color, icon, duration(seconds), duration(prior), change(seconds, prior)));
            if (seconds > 0) {
                double lower = cumulative * 100.0 / total;
                cumulative += seconds;
                double upper = cumulative * 100.0 / total;
                stops.add(color + " " + lower + "% " + upper + "%");
                focus.add(new CategoryFocus(name, color, icon, summaryDuration(seconds), percent(seconds, total), upper - lower));
            }
        }

        List<CategoryFocus> trendSeries = List.copyOf(focus);
        var trend = new ArrayList<CategoryPoint>();
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        DateTimeFormatter bucketFormatter = days > 90
                ? (start.getYear() != end.getYear() ? MONTH_YEAR : MONTH)
                : DAY;
        for (LocalDate date = start; !trendSeries.isEmpty() && !date.isAfter(end); ) {
            LocalDate next = nextTrendBucket(date, days);
            var values = new ArrayList<CategoryValue>();
            for (var category : trendSeries) {
                var daily = categoryDays.get(category.name());
                long seconds = 0;
                for (LocalDate day = date; day.isBefore(next) && !day.isAfter(end); day = day.plusDays(1)) {
                    seconds += daily.getOrDefault(day, 0L);
                }
                values.add(new CategoryValue(seconds, duration(seconds)));
            }
            trend.add(new CategoryPoint(bucketFormatter.format(date), values));
            date = next;
        }
        return new CategoryAnalytics(focus, String.join(", ", stops), trendSeries, trend, comparisons);
    }

    private static LocalDate nextTrendBucket(LocalDate date, long days) {
        return days > 90 ? date.withDayOfMonth(1).plusMonths(1) : date.plusDays(days > 31 ? 7 : 1);
    }

    private static SessionAnalytics sessionAnalytics(LocalDate start, LocalDate end, LocalDate previousStart,
                                                      List<TaskTimeLog> logs, Map<LocalDate, Long> secondsByDay) {
        var endCounts = new HashMap<LocalDate, Long>();
        int[][] heat = new int[7][24];
        long[] distribution = new long[SESSION_RANGES.size()];
        long completed = 0;
        long priorCompleted = 0;
        long durationSum = 0;
        long priorDurationSum = 0;
        for (TaskTimeLog log : logs) {
            LocalDateTime started = log.getStartedAt();
            if (inRange(started.toLocalDate(), start, end)) {
                heat[started.getDayOfWeek().getValue() - 1][started.getHour()]++;
            }

            LocalDate finished = log.getEndedAt().toLocalDate();
            long seconds = log.getDurationSeconds();
            if (inRange(finished, start, end)) {
                endCounts.merge(finished, 1L, Long::sum);
                completed++;
                durationSum += seconds;
                int range = seconds < 300 ? 0 : seconds < 900 ? 1 : seconds < 1800 ? 2 : seconds <= 3600 ? 3 : 4;
                distribution[range]++;
            } else if (inRange(finished, previousStart, start.minusDays(1))) {
                priorCompleted++;
                priorDurationSum += seconds;
            }
        }

        var slices = new ArrayList<StatusSlice>();
        var stops = new ArrayList<String>();
        long cumulative = 0;
        for (int index = 0; index < distribution.length; index++) {
            long count = distribution[index];
            String color = SESSION_COLORS.get(index);
            slices.add(new StatusSlice(SESSION_RANGES.get(index), count, percent(count, completed), color));
            if (count > 0) {
                double lower = cumulative * 100.0 / completed;
                cumulative += count;
                stops.add(color + " " + lower + "% " + cumulative * 100.0 / completed + "%");
            }
        }

        var weekdayTotals = new ArrayList<Long>();
        for (int[] day : heat) {
            long count = 0;
            for (int hour : day) count += hour;
            weekdayTotals.add(count);
        }
        long peakDay = weekdayTotals.stream().mapToLong(Long::longValue).max().orElse(0);
        var weekdays = new ArrayList<WeekdaySessions>();
        for (int index = 0; index < WEEKDAYS.size(); index++) {
            long count = weekdayTotals.get(index);
            weekdays.add(new WeekdaySessions(WEEKDAYS.get(index), count, percent(count, peakDay)));
        }

        long average = completed == 0 ? 0 : Math.round((double) durationSum / completed);
        long priorAverage = priorCompleted == 0 ? 0 : Math.round((double) priorDurationSum / priorCompleted);
        return new SessionAnalytics(completed, change(completed, priorCompleted), summaryDuration(average), average,
                change(average, priorAverage), sessionTrend(start, end, endCounts, secondsByDay),
                slices, String.join(", ", stops), weekdays, heatmap(heat, "sessions"));
    }

    private static List<SessionPoint> sessionTrend(LocalDate start, LocalDate end, Map<LocalDate, Long> endCounts,
                                                   Map<LocalDate, Long> secondsByDay) {
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        DateTimeFormatter bucketFormatter = days > 90
                ? (start.getYear() != end.getYear() ? MONTH_YEAR : MONTH)
                : DAY;
        var points = new ArrayList<SessionPoint>();
        for (LocalDate date = start; !date.isAfter(end); ) {
            LocalDate next = nextTrendBucket(date, days);
            long count = 0;
            long seconds = 0;
            for (LocalDate day = date; day.isBefore(next) && !day.isAfter(end); day = day.plusDays(1)) {
                count += endCounts.getOrDefault(day, 0L);
                seconds += secondsByDay.getOrDefault(day, 0L);
            }
            points.add(new SessionPoint(bucketFormatter.format(date), count, seconds, duration(seconds)));
            date = next;
        }
        return points;
    }

    private static List<List<HeatCell>> heatmap(int[][] heat, String unit) {
        int peak = 0;
        for (int[] day : heat) {
            for (int count : day) peak = Math.max(peak, count);
        }
        var rows = new ArrayList<List<HeatCell>>();
        for (int day = 0; day < heat.length; day++) {
            var cells = new ArrayList<HeatCell>();
            for (int hour = 0; hour < heat[day].length; hour++) {
                int count = heat[day][hour];
                int intensity = peak == 0 ? 0 : (int) Math.ceil(count * 90.0 / peak);
                cells.add(new HeatCell(intensity, "%s %02d:00 · %d %s".formatted(WEEKDAYS.get(day), hour, count, unit)));
            }
            rows.add(cells);
        }
        return rows;
    }

    private static Map<LocalDate, Long> dailySeconds(TaskTimeLog log) {
        var daily = log.getDailySeconds();
        if (daily != null) return daily;
        var calculated = new HashMap<LocalDate, Long>();
        var intervals = log.getTimerIntervals();
        if (intervals == null) {
            LocalDateTime ended = log.getEndedAt();
            TimerDailySeconds.addInterval(calculated, ended.minusSeconds(log.getDurationSeconds()), ended);
        } else {
            intervals.forEach(interval -> TimerDailySeconds.addInterval(calculated, interval.start(), interval.end()));
        }
        return calculated;
    }

    private static boolean inRange(LocalDate day, LocalDate start, LocalDate end) {
        return !day.isBefore(start) && !day.isAfter(end);
    }

    private static long completionCount(List<TaskActivity> events) {
        return events.stream().filter(event -> event.getAction() == Action.COMPLETED)
                .map(TaskActivity::getTaskId).distinct().count();
    }

    private static String summaryDuration(long seconds) {
        return seconds < 60 ? "0m" : Task.formatCompactSeconds(seconds);
    }

    private static String duration(long seconds) {
        return seconds == 0 ? "0m" : Task.formatSeconds(seconds);
    }

    private static int percent(long value, long total) {
        return total == 0 ? 0 : (int) Math.round(value * 100.0 / total);
    }

    private static String change(long value, long previous) {
        if (previous == 0) return value == 0 ? "0%" : "No prior activity";
        long delta = Math.round((value - previous) * 100.0 / previous);
        return (delta > 0 ? "+" : "") + delta + "%";
    }

    public record Point(String label, long activities, long seconds) {}
    public record HeatCell(int intensity, String label) {}
    public record StatusSlice(String label, long count, int percent, String color) {}
    public record CategoryTime(String name, String duration, int percent, String icon) {}
    public record Session(Long id, String task, String category, String ended, String duration) {}
    public record SessionPoint(String label, long count, long seconds, String duration) {}
    public record WeekdaySessions(String day, long count, int height) {}
    public record SessionAnalytics(long total, String totalChange, String average, long averageSeconds, String averageChange,
                                   List<SessionPoint> trend, List<StatusSlice> distribution, String stops,
                                   List<WeekdaySessions> weekdays, List<List<HeatCell>> heatmap) {}
    public record CategoryFocus(String name, String color, String icon, String duration, int percent, double share) {}
    public record CategoryComparison(String name, String color, String icon, String current, String previous, String change) {}
    public record CategoryValue(long seconds, String duration) {}
    public record CategoryPoint(String label, List<CategoryValue> values) {}
    public record CategoryAnalytics(List<CategoryFocus> focus, String stops, List<CategoryFocus> trendSeries,
                                    List<CategoryPoint> trend, List<CategoryComparison> comparisons) {}
    public record ActivityReport(long completed, long activities, String worked, long workedSeconds, int activeDays, long days,
                                 String completedChange, String activityChange, String workedChange,
                                 List<Point> points, List<List<HeatCell>> heatmap, int taskCount,
                                 List<StatusSlice> statuses, String statusStops, List<CategoryTime> categories,
                                 int sessionCount, List<Session> sessions, SessionAnalytics workSessions,
                                 CategoryAnalytics categoryAnalytics) {
        public int activeRate() { return percent(activeDays, days); }
    }
}
