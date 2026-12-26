package com.productivity.app.web;

import com.productivity.app.service.Accounts;
import com.productivity.core.common.DateTimeUtils;
import com.productivity.core.security.Workspace;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TimerDailySeconds;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.WorkCalendar;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class DashboardController {
    private static final Path MAC_DMG = Path.of("bin", "mac", "Focus-1.0.0.dmg");
    private final TaskService tasks;
    private final TaskRepository taskRepository;
    private final TaskTimeLogRepository timeLogs;
    private final Accounts accounts;

    @Autowired
    private WorkCalendar workCalendar;

    public DashboardController(TaskService tasks, @Autowired(required = false) TaskRepository taskRepository,
                               TaskTimeLogRepository timeLogs) {
        this(tasks, taskRepository, timeLogs, null);
    }

    @Autowired
    public DashboardController(TaskService tasks, @Autowired(required = false) TaskRepository taskRepository,
                               TaskTimeLogRepository timeLogs, @Autowired(required = false) Accounts accounts) {
        this.tasks = tasks;
        this.taskRepository = taskRepository;
        this.timeLogs = timeLogs;
        this.accounts = accounts;
    }

    @GetMapping({"/", "/dashboard"})
    public String dashboard(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                            @RequestParam(required = false) Integer month,
                            @RequestParam(required = false) Integer year,
                            @RequestParam(defaultValue = "false") boolean completedOnly,
                            Model model) {
        if (date == null && month != null && year != null && month >= 1 && month <= 12 && year >= 1 && year <= 9999) {
            return "redirect:/dashboard?date=" + LocalDate.of(year, month, 1);
        }
        LocalDate today = LocalDate.now();
        LocalDate selectedDate = date != null ? date : today;
        boolean isToday = selectedDate.equals(today);
        model.addAttribute("pageTitle", "Dashboard");
        model.addAttribute("today", today);
        model.addAttribute("dashboardNextDay", today.plusDays(1).atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli());
        model.addAttribute("selectedDate", selectedDate);
        model.addAttribute("isToday", isToday);

        // Dynamic greeting based on current time and authenticated user name
        int hour = LocalTime.now().getHour();
        String greetingPrefix = (hour >= 5 && hour < 12) ? "Good Morning" : (hour >= 12 && hour < 17) ? "Good Afternoon" : "Good Evening";
        String userName = resolveUserName();
        String greeting = userName != null
                ? greetingPrefix + ", " + userName + "! 👋"
                : greetingPrefix + "! 👋";
        model.addAttribute("greeting", greeting);
        model.addAttribute("userName", userName);

        LocalDate openingWeek = isToday ? calendarStart(today)
                : selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate monthStart = selectedDate.withDayOfMonth(1);
        LocalDate monthEnd = selectedDate.with(TemporalAdjusters.lastDayOfMonth());
        LocalDate start = monthStart.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate end = monthEnd.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
        if (openingWeek.isBefore(start)) openingWeek = start;
        Set<LocalDate> scheduledDates = taskRepository == null ? Set.of()
                : Set.copyOf(taskRepository.findActivePlannedDates(start, end));

        Map<LocalDate, WorkCalendar.Day> workDays = workCalendar == null ? Map.of() : workCalendar.calendar(start, end);
        var locations = workCalendar == null ? Map.<LocalDate, WorkCalendar.CheckIn>of() : workCalendar.locations(start, end);
        model.addAttribute("todayCheckIn", workCalendar == null ? null : workCalendar.locations(today, today).get(today));
        if (workCalendar != null) {
            var preferences = workCalendar.preferences();
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
                if (!preferences.worksOn(day.getDayOfWeek())) {
                    workDays.putIfAbsent(day, new WorkCalendar.Day(day, WorkCalendar.Reason.WEEKEND, false));
                }
            }
            model.addAttribute("missedWorkDays", workCalendar.pending(today));
            model.addAttribute("workReasons", workCalendar.reminderChoices());
        }

        List<List<DayView>> calendarWeeks = new ArrayList<>();
        for (LocalDate monday = start; !monday.isAfter(end); monday = monday.plusWeeks(1)) {
            List<DayView> days = new ArrayList<>(7);
            for (int offset = 0; offset < 7; offset++) {
                LocalDate day = monday.plusDays(offset);
                boolean isCurrentDayToday = day.equals(today);
                boolean isCurrentDaySelected = day.equals(selectedDate);
                days.add(new DayView(day, day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                        day.getDayOfMonth(), isCurrentDayToday, isCurrentDaySelected, scheduledDates.contains(day), workDays.get(day), locations.get(day)));
            }
            calendarWeeks.add(days);
        }
        model.addAttribute("calendarWeeks", calendarWeeks);
        model.addAttribute("calendarOpeningWeek", openingWeek);
        model.addAttribute("prevMonthDate", monthStart.minusMonths(1));
        model.addAttribute("nextMonthDate", monthStart.plusMonths(1));

        LocalDate trendStart = selectedDate.minusDays(6);
        LocalDate priorStart = trendStart.minusWeeks(1);
        List<Task> boardTasks = tasks == null ? List.of() : tasks.forBoard(selectedDate);
        List<Task> plannedTasks = boardTasks.stream()
                .filter(task -> task.getStatus() != TaskStatus.BLOCKED)
                .filter(task -> !isToday || task.getStatus() != TaskStatus.COMPLETED)
                .toList();
        List<Task> completedTasks = tasks != null ? tasks.completed("", null, priorStart, selectedDate) : List.of();
        var completionsByDate = completedTasks.stream()
                .collect(Collectors.groupingBy(task -> task.getCompletedAt().toLocalDate()));
        List<Task> dateTasks = mergeTasks(plannedTasks, completionsByDate.getOrDefault(selectedDate, List.of()));
        var plannedByDate = taskRepository == null
                ? Map.<LocalDate, List<Task>>of()
                : taskRepository.findByPlannedDateBetweenAndArchivedFalse(priorStart, selectedDate.minusDays(1)).stream()
                        .filter(task -> task.getStatus() != TaskStatus.BLOCKED)
                        .collect(Collectors.groupingBy(Task::getPlannedDate));

        List<TrendPoint> history = new ArrayList<>(14);
        for (LocalDate day = priorStart; day.isBefore(selectedDate); day = day.plusDays(1)) {
            var dayTasks = mergeTasks(plannedByDate.getOrDefault(day, List.of()), completionsByDate.getOrDefault(day, List.of()));
            history.add(trendPoint(day, dayTasks));
        }
        var selectedDay = trendPoint(selectedDate, dateTasks);
        history.add(selectedDay);
        var trend = history.subList(7, 14);
        Set<LocalDate> excluded = workCalendar == null ? Set.of() : workCalendar.excludedDays(priorStart, selectedDate);
        Integer average = averageRate(trend, excluded);
        Integer priorAverage = averageRate(history.subList(0, 7), excluded);
        Integer change = average == null || priorAverage == null || priorAverage == 0
                ? null : (int) Math.round((average - priorAverage) * 100.0 / priorAverage);
        var delivered = completedTasks.stream()
                .filter(task -> !task.getCompletedAt().toLocalDate().isBefore(trendStart) && task.getDeadline() != null)
                .toList();
        long onTime = delivered.stream().filter(task -> !task.getCompletedAt().toLocalDate().isAfter(task.getDeadline())).count();
        long focusSeconds = timeLogs.findOverlapping(trendStart.atStartOfDay(), selectedDate.plusDays(1).atStartOfDay()).stream()
                .mapToLong(log -> trendStart.datesUntil(selectedDate.plusDays(1)).mapToLong(log::secondsOn).sum())
                .sum();
        if (taskRepository != null) {
            LocalDateTime now = LocalDateTime.now();
            for (Task openTask : taskRepository.findOpenTimerTasks("", null, TaskTimerStatus.STOPPED)) {
                Map<LocalDate, Long> daily = openTask.getTimerDailySeconds();
                for (LocalDate day = trendStart; !day.isAfter(selectedDate); day = day.plusDays(1)) {
                    if (daily != null) {
                        focusSeconds += daily.getOrDefault(day, 0L);
                    }
                    if (openTask.getTimerStatus() == TaskTimerStatus.RUNNING && openTask.getTimerStartedAt() != null) {
                        focusSeconds += TimerDailySeconds.onDay(openTask.getTimerStartedAt(), now, day);
                    }
                }
            }
        }
        long active = dateTasks.stream().filter(task -> task.getStatus() == TaskStatus.IN_PROGRESS).count();

        List<Task> overdueTasks = tasks == null
                ? (taskRepository == null ? List.of() : taskRepository.findByDeadlineBeforeAndStatusNotInAndArchivedFalseOrderByDeadlineAsc(today, TaskService.NON_OVERDUE_STATUSES))
                : tasks.overdue();
        model.addAttribute("summary", buildSummary(selectedDay.rate(), overdueTasks.size()));
        model.addAttribute("completion", new CompletionView(selectedDay.completed(), active,
                selectedDay.total() - selectedDay.completed() - active, Math.min(100 - selectedDay.rate(), percent(active, selectedDay.total())),
                trend, average, change, delivered.isEmpty() ? null : percent(onTime, delivered.size()),
                Task.formatCompactSeconds(focusSeconds)));
        List<com.productivity.task.service.TaskTableRow> dashboardRows = tasks == null
                ? List.of()
                : tasks.tableRowsForDay(dateTasks, selectedDate);
        var completedRows = dashboardRows.stream()
                .filter(row -> row.status() == TaskStatus.COMPLETED && row.completedAt() != null
                        && row.completedAt().toLocalDate().equals(selectedDate))
                .toList();
        var visibleRows = completedOnly || tasks == null ? completedRows : tasks.tableRowsForDay(
                mergeTasks(dateTasks, boardTasks.stream().filter(task -> task.getStatus() == TaskStatus.BLOCKED).toList()),
                selectedDate);
        Map<Long, String> rollbackStatusesByTask = new java.util.HashMap<>();
        if (tasks != null) {
            for (var row : visibleRows) {
                if (!row.historical() && row.status() == TaskStatus.COMPLETED) {
                    rollbackStatusesByTask.put(row.task().getId(),
                            tasks.rollbackTargets(row.task().getId()).stream()
                                    .map(Enum::name)
                                    .collect(Collectors.joining(",")));
                }
            }
        }
        model.addAttribute("todayTasks", dateTasks);
        model.addAttribute("dashboardTaskRows", visibleRows);
        model.addAttribute("completedOnly", completedOnly);
        model.addAttribute("rollbackStatusesByTask", rollbackStatusesByTask);
        model.addAttribute("todayCount", dashboardRows.size());
        model.addAttribute("todayCompletedCount", completedRows.size());
        model.addAttribute("overduePreview", buildOverduePreview(overdueTasks, today));
        return "dashboard";
    }

    @GetMapping("/instructions")
    public String instructions(Model model) {
        model.addAttribute("pageTitle", "Instructions");
        model.addAttribute("macDmgAvailable", macInstaller().isReadable());
        model.addAttribute("sourceInstructions",
                !Boolean.getBoolean("focus.packaged") && !Boolean.getBoolean("focus.portable"));
        return "instructions";
    }

    private Resource macInstaller() {
        for (Path base : List.of(Path.of(""), Path.of(".."))) {
            Path file = base.resolve(MAC_DMG);
            if (Files.isRegularFile(file) && Files.isReadable(file)) return new FileSystemResource(file);
        }
        return new ClassPathResource("installers/" + MAC_DMG.getFileName());
    }

    @GetMapping("/instructions/mac/download")
    public ResponseEntity<Resource> downloadMacDmg() {
        Resource app = macInstaller();
        if (!app.isReadable()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/x-apple-diskimage"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + MAC_DMG.getFileName() + "\"")
                .body(app);
    }

    private String resolveUserName() {
        if (accounts == null) return null;
        UUID accountId = Workspace.current();
        return accounts.fullName(accountId);
    }

    private SummaryView buildSummary(int completionRate, int overdueCount) {
        long inProgress = taskRepository == null ? 0
                : taskRepository.countByStatusAndArchivedFalse(TaskStatus.IN_PROGRESS);
        return new SummaryView(inProgress, overdueCount, completionRate);
    }

    private List<OverdueItem> buildOverduePreview(List<Task> overdueTasks, LocalDate today) {
        if (overdueTasks.isEmpty()) {
            return List.of();
        }
        return overdueTasks.stream()
                .limit(5)
                .map(task -> new OverdueItem(task, DateTimeUtils.daysOverdue(task.getDeadline(), today)))
                .toList();
    }

    private static List<Task> mergeTasks(List<Task> planned, List<Task> completed) {
        var result = new ArrayList<>(planned);
        var ids = planned.stream().map(Task::getId).collect(Collectors.toSet());
        completed.stream().filter(task -> ids.add(task.getId())).forEach(result::add);
        return result;
    }

    private static TrendPoint trendPoint(LocalDate date, List<Task> tasks) {
        long completed = tasks.stream().filter(task -> task.getStatus() == TaskStatus.COMPLETED).count();
        return new TrendPoint(date, completed, tasks.size(), percent(completed, tasks.size()));
    }

    private static int percent(long count, long total) {
        return total == 0 ? 0 : (int) Math.round(count * 100.0 / total);
    }

    private static Integer averageRate(List<TrendPoint> points, Set<LocalDate> excluded) {
        var average = points.stream().filter(point -> point.total() > 0 && !excluded.contains(point.date())).mapToInt(TrendPoint::rate).average();
        return average.isPresent() ? (int) Math.round(average.getAsDouble()) : null;
    }

    static LocalDate calendarStart(LocalDate today) {
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return today.getDayOfWeek().getValue() <= DayOfWeek.WEDNESDAY.getValue()
                ? monday.minusWeeks(1) : monday;
    }

    public record DayView(LocalDate date, String dayName, int dayNumber, boolean isToday, boolean isSelected, boolean hasTasks, WorkCalendar.Day workDay, WorkCalendar.CheckIn checkIn) {}
    public record SummaryView(long inProgress, long overdue, int completionRate) {}
    public record OverdueItem(Task task, long daysOverdue) {}
    public record TrendPoint(LocalDate date, long completed, int total, int rate) {}
    public record CompletionView(long completed, long inProgress, long remaining, int inProgressPercent,
                                 List<TrendPoint> trend, Integer average, Integer change, Integer onTime, String focusLogged) {}
}
