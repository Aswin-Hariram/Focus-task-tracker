package com.productivity.history.controller;

import com.productivity.category.service.CategoryService;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.progress.service.TaskTimelineService;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TimerDailySeconds;
import com.productivity.task.entity.TimerInterval;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.service.TaskService;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
@ConditionalOnProperty(name = "focus.modules.history", havingValue = "true", matchIfMissing = true)
public class HistoryController {
    private final TaskActivityRepository activity;
    private final CategoryService categories;
    private final TaskService tasks;
    private final TaskTimeLogRepository timeLogs;
    private final TaskTimelineService taskTimelines;

    public HistoryController(TaskActivityRepository activity, CategoryService categories, TaskService tasks,
                             TaskTimeLogRepository timeLogs, TaskTimelineService taskTimelines) {
        this.activity = activity;
        this.categories = categories;
        this.tasks = tasks;
        this.timeLogs = timeLogs;
        this.taskTimelines = taskTimelines;
    }

    @GetMapping("/history")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public String history(@RequestParam(required = false) String query,
                          @RequestParam(required = false) Long category,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          @RequestParam(required = false) Action action,
                          @RequestParam(required = false) TaskStatus status,
                          @RequestParam(required = false) Long event,
                          @RequestParam(defaultValue = "activity") String tab,
                          @RequestParam(defaultValue = "list") String view,
                          @RequestParam(defaultValue = "newest") String sort,
                          Model model) {
        LocalDate today = LocalDate.now();
        String search = query == null ? "" : query.strip();
        boolean invalidRange = from != null && to != null && to.isBefore(from);
        LocalDateTime start = from == null ? LocalDate.of(1, 1, 1).atStartOfDay() : from.atStartOfDay();
        LocalDateTime end = to == null ? LocalDate.of(9999, 12, 31).atStartOfDay() : to.plusDays(1).atStartOfDay();
        List<TaskActivity> matching = new ArrayList<>(invalidRange ? List.of() : activity.search(search, category, start, end));
        if (!invalidRange) {
            if (timeLogs != null) {
                for (TaskTimeLog log : timeLogs.findForWorkSummary(search, category)) {
                    LocalDateTime endedAt = log.getEndedAt();
                    if (endedAt != null && !endedAt.isBefore(start) && endedAt.isBefore(end)) {
                        Task t = log.getTask();
                        if (t != null) {
                            Long catId = t.getCategory() != null && t.getCategory().getId() != null ? t.getCategory().getId() : 0L;
                            String catName = t.getCategory() != null && t.getCategory().getName() != null ? t.getCategory().getName() : "General";
                            String catColor = t.getCategory() != null && t.getCategory().getColor() != null ? t.getCategory().getColor() : "#64748b";
                            TaskActivity sessionAct = new TaskActivity(
                                    t.getId(),
                                    t.getName(),
                                    catId,
                                    catName,
                                    catColor,
                                    Action.SESSION,
                                    t.getStatus(),
                                    null,
                                    endedAt,
                                    log.getNote()
                            );
                            sessionAct.setId(-100000L - (log.getId() != null ? log.getId() : 0L));
                            sessionAct.setSessionDuration(log.getFormattedDuration());
                            sessionAct.setSessionStartedAt(log.getStartedAt());
                            sessionAct.setSessions(List.of(log));
                            matching.add(sessionAct);
                        }
                    }
                }
            }

            if (tasks != null) {
                for (Task t : tasks.search(search, category)) {
                    if (t.getStatus() != null && t.getStatus() != com.productivity.task.enums.TaskStatus.YET_TO_START) {
                        boolean hasStatusActivity = matching.stream().anyMatch(a ->
                                Objects.equals(a.getTaskId(), t.getId()) &&
                                (a.getAction() == Action.STATUS_CHANGED || a.getAction() == Action.COMPLETED) &&
                                a.getStatus() == t.getStatus());
                        if (!hasStatusActivity) {
                            LocalDateTime statusTime = t.getStatus() == com.productivity.task.enums.TaskStatus.COMPLETED && t.getCompletedAt() != null
                                    ? t.getCompletedAt()
                                    : (t.getUpdatedAt() != null ? t.getUpdatedAt() : (t.getCreatedAt() != null ? t.getCreatedAt() : LocalDateTime.now()));
                            if (!statusTime.isBefore(start) && statusTime.isBefore(end)) {
                                Action actAction = t.getStatus() == com.productivity.task.enums.TaskStatus.COMPLETED ? Action.COMPLETED : Action.STATUS_CHANGED;
                                Long catId = t.getCategory() != null && t.getCategory().getId() != null ? t.getCategory().getId() : 0L;
                                String catName = t.getCategory() != null && t.getCategory().getName() != null ? t.getCategory().getName() : "General";
                                String catColor = t.getCategory() != null && t.getCategory().getColor() != null ? t.getCategory().getColor() : "#64748b";
                                TaskActivity statusAct = new TaskActivity(
                                        t.getId(),
                                        t.getName(),
                                        catId,
                                        catName,
                                        catColor,
                                        actAction,
                                        t.getStatus(),
                                        com.productivity.task.enums.TaskStatus.YET_TO_START,
                                        statusTime,
                                        t.getCompletionNote()
                                );
                                statusAct.setId(-200000L - (t.getId() != null ? t.getId() : 0L));
                                matching.add(statusAct);
                            }
                        }
                    }
                }
            }

            matching.sort(Comparator.comparing(TaskActivity::getOccurredAt).reversed()
                    .thenComparing(TaskActivity::getId, Comparator.nullsLast(Comparator.reverseOrder())));
            matching = deduplicateActivities(matching);
        }
        List<TaskActivity> visible = matching.stream()
                .filter(item -> action == null || item.getAction() == action)
                .filter(item -> status == null || item.getStatus() == status)
                .toList();
        if ("timeline".equals(view)) {
            visible = groupConsecutiveSessions(visible);
        }
        boolean oldestFirst = "oldest".equals(sort);
        if (oldestFirst) {
            // Keep deduplication and timeline session group IDs independent of display order.
            visible = new ArrayList<>(visible);
            Collections.reverse(visible);
        }
        var groups = visible.stream().collect(Collectors.groupingBy(item -> item.getOccurredAt().toLocalDate(),
                LinkedHashMap::new, Collectors.toList()));
        TaskActivity selected = visible.stream().filter(item -> Objects.equals(item.getId(), event))
                .findFirst().orElse(visible.isEmpty() ? null : visible.get(0));

        model.addAttribute("pageTitle", "History");
        model.addAttribute("query", query);
        model.addAttribute("selectedCategory", category);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("action", action);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("actions", Action.values());
        model.addAttribute("actionTabs", List.of(Action.COMPLETED, Action.STATUS_CHANGED, Action.SESSION, Action.CREATED, Action.DELETED));
        model.addAttribute("timeline", "timeline".equals(view));
        model.addAttribute("view", "timeline".equals(view) ? "timeline" : "list");
        model.addAttribute("historySort", oldestFirst ? "oldest" : "newest");
        model.addAttribute("categories", categories.findAll());
        model.addAttribute("historyToday", today);
        model.addAttribute("yesterday", today.minusDays(1));
        model.addAttribute("groups", groups);
        model.addAttribute("earlierCount", visible.stream()
                .filter(item -> item.getOccurredAt().toLocalDate().isBefore(today.minusDays(1))).count());
        model.addAttribute("total", matching.size());
        model.addAttribute("completionCount", matching.stream().filter(item -> item.getAction() == Action.COMPLETED)
                .map(TaskActivity::getTaskId).distinct().count());
        WorkSummary work = summarizeWork(search, category, from, to);
        model.addAttribute("workedTime", work.time());
        model.addAttribute("workedDayCount", work.days());
        model.addAttribute("selected", selected);
        if (invalidRange) {
            model.addAttribute("error", "End date cannot be before the start date");
        }
        if (selected != null) {
            addTaskPanel(model, selected, tab);
        }
        return "history";
    }

    @GetMapping("/history/work-summary")
    @ResponseBody
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkSummary workSummary(@RequestParam(defaultValue = "") String query,
                                   @RequestParam(required = false) Long category,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return summarizeWork(query.strip(), category, from, to);
    }

    private WorkSummary summarizeWork(String query, Long category, LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) return new WorkSummary("0", 0, false);

        Map<LocalDate, Long> totals = new HashMap<>();
        List<TimerInterval> intervals = new ArrayList<>();
        for (TaskTimeLog log : timeLogs.findForWorkSummary(query, category)) {
            Map<LocalDate, Long> recordedDays = log.getDailySeconds();
            LocalDateTime end = log.getEndedAt();
            List<TimerInterval> recordedIntervals = log.getTimerIntervals();
            if (recordedIntervals != null) {
                intervals.addAll(recordedIntervals);
            } else if (recordedDays != null) {
                TimerInterval.addLegacyIntervals(intervals, recordedDays, end);
            } else {
                intervals.add(new TimerInterval(end.minusSeconds(log.getDurationSeconds()), end));
            }
            if (recordedDays == null) {
                recordedDays = new HashMap<>();
                TimerDailySeconds.addInterval(recordedDays, end.minusSeconds(log.getDurationSeconds()), end);
            }
            mergeWorkedDays(totals, recordedDays, from, to);
        }
        LocalDateTime now = LocalDateTime.now();
        boolean running = false;
        for (Task task : tasks.findOpenTimerTasks(query, category)) {
            Map<LocalDate, Long> sessionDays = task.getTimerDailySeconds();
            intervals.addAll(task.recordedTimerIntervals());
            LocalDateTime sessionStart = task.getTimerSessionStartedAt();
            if (sessionStart != null) sessionDays.putIfAbsent(sessionStart.toLocalDate(), 0L);
            LocalDateTime runningStart = task.getTimerStartedAt();
            if (task.getTimerStatus() == TaskTimerStatus.RUNNING && runningStart != null && !runningStart.isAfter(now)) {
                running = true;
                sessionDays.putIfAbsent(runningStart.toLocalDate(), 0L);
                TimerDailySeconds.addInterval(sessionDays, runningStart, now);
                intervals.add(new TimerInterval(runningStart, now));
            }
            mergeWorkedDays(totals, sessionDays, from, to);
        }
        long seconds = elapsedSeconds(intervals, from, to);
        return new WorkSummary(seconds == 0 ? "0" : Task.formatSeconds(seconds), totals.size(), running);
    }

    private long elapsedSeconds(List<TimerInterval> intervals, LocalDate from, LocalDate to) {
        LocalDateTime lower = from == null ? LocalDateTime.MIN : from.atStartOfDay();
        LocalDateTime upper = to == null || to.equals(LocalDate.MAX) ? LocalDateTime.MAX : to.plusDays(1).atStartOfDay();
        intervals.sort(Comparator.comparing(TimerInterval::start));
        Duration elapsed = Duration.ZERO;
        LocalDateTime coveredUntil = lower;
        for (TimerInterval interval : intervals) {
            LocalDateTime start = interval.start().isAfter(coveredUntil) ? interval.start() : coveredUntil;
            LocalDateTime end = interval.end().isBefore(upper) ? interval.end() : upper;
            if (end.isAfter(start)) {
                elapsed = elapsed.plus(Duration.between(start, end));
                coveredUntil = end;
            }
        }
        return elapsed.getSeconds();
    }

    public record WorkSummary(String time, int days, boolean running) {}

    private void mergeWorkedDays(Map<LocalDate, Long> totals, Map<LocalDate, Long> sessionDays, LocalDate from, LocalDate to) {
        sessionDays.forEach((day, seconds) -> {
            if (seconds >= 0 && (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to))) {
                totals.merge(day, seconds, Long::sum);
            }
        });
    }

    private void addTaskPanel(Model model, TaskActivity selected, String tab) {
        List<TaskActivity> events = new ArrayList<>(activity.findByTaskIdOrderByOccurredAtDescIdDesc(selected.getTaskId()));
        if (timeLogs != null) {
            for (TaskTimeLog log : timeLogs.findByTaskIdOrderByStartedAtDesc(selected.getTaskId())) {
                LocalDateTime endedAt = log.getEndedAt();
                Task t = log.getTask();
                String name = t != null ? t.getName() : selected.getTaskName();
                Long catId = t != null && t.getCategory() != null && t.getCategory().getId() != null ? t.getCategory().getId() : selected.getCategoryId();
                String catName = t != null && t.getCategory() != null && t.getCategory().getName() != null ? t.getCategory().getName() : selected.getCategoryName();
                String catColor = t != null && t.getCategory() != null && t.getCategory().getColor() != null ? t.getCategory().getColor() : selected.getCategoryColor();
                TaskActivity sessionAct = new TaskActivity(
                        selected.getTaskId(),
                        name,
                        catId,
                        catName,
                        catColor,
                        Action.SESSION,
                        t != null ? t.getStatus() : selected.getStatus(),
                        null,
                        endedAt != null ? endedAt : log.getStartedAt(),
                        log.getNote()
                );
                sessionAct.setId(-100000L - (log.getId() != null ? log.getId() : 0L));
                sessionAct.setSessionDuration(log.getFormattedDuration());
                sessionAct.setSessionStartedAt(log.getStartedAt());
                sessionAct.setSessions(List.of(log));
                events.add(sessionAct);
            }
        }
        Task selectedTask = null;
        if (tasks != null) {
            try {
                selectedTask = tasks.get(selected.getTaskId());
            } catch (ResourceNotFoundException ignored) {
                // Deleted tasks still have a read-only activity history.
            }
            Task task = selectedTask;
            if (task != null && task.getStatus() != null && task.getStatus() != com.productivity.task.enums.TaskStatus.YET_TO_START) {
                boolean hasStatus = events.stream().anyMatch(e ->
                        (e.getAction() == Action.STATUS_CHANGED || e.getAction() == Action.COMPLETED) &&
                        e.getStatus() == task.getStatus());
                if (!hasStatus) {
                    LocalDateTime statusTime = task.getStatus() == com.productivity.task.enums.TaskStatus.COMPLETED && task.getCompletedAt() != null
                            ? task.getCompletedAt()
                            : (task.getUpdatedAt() != null ? task.getUpdatedAt() : (task.getCreatedAt() != null ? task.getCreatedAt() : LocalDateTime.now()));
                    Action actAction = task.getStatus() == com.productivity.task.enums.TaskStatus.COMPLETED ? Action.COMPLETED : Action.STATUS_CHANGED;
                    Long catId = task.getCategory() != null && task.getCategory().getId() != null ? task.getCategory().getId() : selected.getCategoryId();
                    String catName = task.getCategory() != null && task.getCategory().getName() != null ? task.getCategory().getName() : selected.getCategoryName();
                    String catColor = task.getCategory() != null && task.getCategory().getColor() != null ? task.getCategory().getColor() : selected.getCategoryColor();
                    TaskActivity statusAct = new TaskActivity(
                            task.getId(),
                            task.getName(),
                            catId,
                            catName,
                            catColor,
                            actAction,
                            task.getStatus(),
                            com.productivity.task.enums.TaskStatus.YET_TO_START,
                            statusTime,
                            task.getCompletionNote()
                    );
                    statusAct.setId(-200000L - task.getId());
                    events.add(statusAct);
                }
            }
        }
        events.sort(Comparator.comparing(TaskActivity::getOccurredAt).reversed()
                .thenComparing(TaskActivity::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        events = deduplicateActivities(events);

        boolean deleted = events.stream().anyMatch(item -> item.getAction() == Action.DELETED);
        LocalDateTime created = events.stream().filter(item -> item.getAction() == Action.CREATED)
                .map(TaskActivity::getOccurredAt).findFirst().orElse(null);
        LocalDateTime completed = events.stream().filter(item -> item.getAction() == Action.COMPLETED)
                .map(TaskActivity::getOccurredAt).findFirst().orElse(null);
        model.addAttribute("tab", switch (tab) {
            case "details", "related" -> tab;
            default -> "activity";
        });
        model.addAttribute("taskEvents", events);
        if (!deleted && selectedTask != null && !"details".equals(tab) && !"related".equals(tab)) {
            model.addAttribute("task", selectedTask);
            model.addAttribute("taskTimeline", taskTimelines.forTask(selectedTask));
        }
        model.addAttribute("deleted", deleted);
        model.addAttribute("created", created);
        model.addAttribute("completed", completed);
        if (created != null && completed != null && !completed.isBefore(created)) {
            Duration elapsed = Duration.between(created, completed);
            model.addAttribute("duration", elapsed.toDays() > 0
                    ? elapsed.toDays() + " d " + elapsed.toHoursPart() + " hr"
                    : elapsed.toHours() + " hr " + elapsed.toMinutesPart() + " min");
        }
        if ("related".equals(tab)) {
            model.addAttribute("relatedTasks", tasks.search(null, selected.getCategoryId()).stream()
                    .filter(task -> !task.getId().equals(selected.getTaskId())).limit(8).toList());
        }
    }

    List<TaskActivity> deduplicateActivities(List<TaskActivity> items) {
        if (items == null || items.isEmpty()) return List.of();
        Map<Long, List<LocalDateTime>> createdTimes = new HashMap<>();
        for (TaskActivity item : items) {
            if (item.getAction() == Action.CREATED && item.getOccurredAt() != null) {
                createdTimes.computeIfAbsent(item.getTaskId(), k -> new ArrayList<>()).add(item.getOccurredAt());
            }
        }
        List<TaskActivity> result = new ArrayList<>();
        for (TaskActivity current : items) {
            if (current.getAction() == Action.UPDATED && current.getOccurredAt() != null) {
                List<LocalDateTime> creates = createdTimes.get(current.getTaskId());
                if (creates != null && creates.stream().anyMatch(t ->
                        Math.abs(Duration.between(t, current.getOccurredAt()).toSeconds()) <= 3)) {
                    continue;
                }
            }
            boolean duplicate = result.stream().anyMatch(prev ->
                    Objects.equals(prev.getTaskId(), current.getTaskId()) &&
                    prev.getAction() == current.getAction() &&
                    current.getAction() != Action.SESSION &&
                    (prev.getStatus() == current.getStatus() || current.getAction() == Action.CREATED) &&
                    prev.getOccurredAt() != null && current.getOccurredAt() != null &&
                    (current.getAction() == Action.COMPLETED || current.getAction() == Action.STATUS_CHANGED
                            ? prev.getOccurredAt().equals(current.getOccurredAt())
                            : Math.abs(Duration.between(prev.getOccurredAt(), current.getOccurredAt()).toSeconds()) <= 3));
            if (!duplicate) {
                result.add(current);
            }
        }
        return result;
    }

    List<TaskActivity> groupConsecutiveSessions(List<TaskActivity> items) {
        if (items == null || items.isEmpty()) return List.of();
        List<TaskActivity> result = new ArrayList<>();
        int i = 0;
        while (i < items.size()) {
            TaskActivity current = items.get(i);
            if (current.getAction() == Action.SESSION) {
                List<TaskTimeLog> combinedLogs = new ArrayList<>(current.getSessions());
                int j = i + 1;
                while (j < items.size() &&
                        items.get(j).getAction() == Action.SESSION &&
                        Objects.equals(items.get(j).getTaskId(), current.getTaskId()) &&
                        items.get(j).getOccurredAt() != null && current.getOccurredAt() != null &&
                        items.get(j).getOccurredAt().toLocalDate().equals(current.getOccurredAt().toLocalDate())) {
                    combinedLogs.addAll(items.get(j).getSessions());
                    j++;
                }
                if (combinedLogs.size() > 1) {
                    combinedLogs.sort(Comparator.comparing(TaskTimeLog::getStartedAt));
                    long totalSeconds = combinedLogs.stream().mapToLong(TaskTimeLog::getDurationSeconds).sum();
                    current.setSessions(combinedLogs);
                    current.setSessionDuration(Task.formatSeconds(totalSeconds));
                    current.setSessionStartedAt(combinedLogs.get(0).getStartedAt());
                }
                result.add(current);
                i = j;
            } else {
                result.add(current);
                i++;
            }
        }
        return result;
    }
}
