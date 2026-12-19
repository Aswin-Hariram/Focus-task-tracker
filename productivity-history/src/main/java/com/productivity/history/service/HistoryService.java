package com.productivity.history.service;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.history.dto.request.HistorySearchRequest;
import com.productivity.history.dto.response.CompletedTaskResponse;
import com.productivity.history.dto.response.TaskHistoryDetailResponse;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.service.ProgressService;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.entity.TaskIteration;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class HistoryService {
    private static final long SYNTHETIC_SESSION_ID_BASE = -1_000_000_000_000L;
    private static final long SYNTHETIC_STATUS_ID_BASE = -2_000_000_000_000L;

    public record WorkSummary(String time, int days, boolean running, long seconds) {}

    private final TaskService tasks;
    private final ProgressService progress;
    private final AttachmentService attachments;
    private final TaskActivityRepository activity;
    private final TaskTimeLogRepository timeLogs;

    public HistoryService(TaskService tasks, ProgressService progress, AttachmentService attachments) {
        this(tasks, progress, attachments, null, null);
    }

    @Autowired
    public HistoryService(TaskService tasks, ProgressService progress, AttachmentService attachments,
                          TaskActivityRepository activity, TaskTimeLogRepository timeLogs) {
        this.tasks = tasks;
        this.progress = progress;
        this.attachments = attachments;
        this.activity = activity;
        this.timeLogs = timeLogs;
    }

    public List<Task> search(String query, Long categoryId, LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("Completion end date cannot be before the start date");
        }
        return tasks.completed(query, categoryId, from, to);
    }

    public List<CompletedTaskResponse> search(HistorySearchRequest request) {
        if (request == null) {
            return search(null, null, null, null).stream().map(CompletedTaskResponse::from).toList();
        }
        return search(request.query(), request.categoryId(), request.from(), request.to())
                .stream()
                .map(CompletedTaskResponse::from)
                .toList();
    }

    public TaskHistoryDetailResponse getTaskHistory(Long taskId) {
        Task task = tasks.get(taskId);
        List<ProgressUpdate> updates = progress.forTask(taskId);
        List<Attachment> taskAttachments = attachments.allFilesForTask(taskId);
        List<ReferenceLink> links = attachments.linksForTask(taskId);
        List<TaskIteration> iterations = tasks.iterationsForTask(taskId);
        return new TaskHistoryDetailResponse(
                CompletedTaskResponse.from(task),
                updates,
                taskAttachments,
                links,
                iterations
        );
    }

    public List<TaskActivity> loadMatchingActivities(String search, Long category, LocalDateTime start, LocalDateTime end) {
        String normalizedSearch = search == null ? "" : search.strip();
        List<TaskActivity> matching = new ArrayList<>(activity != null ? activity.search(normalizedSearch, category, start, end) : List.of());
        if (timeLogs != null) {
            List<TaskTimeLog> logs = timeLogs.findForWorkSummary(normalizedSearch, category).stream()
                    .filter(log -> log.getTask() != null && log.getEndedAt() != null
                            && !log.getEndedAt().isBefore(start) && log.getEndedAt().isBefore(end))
                    .toList();
            var taskIds = logs.stream().map(log -> log.getTask().getId()).distinct().toList();
            Map<Long, List<TaskActivity>> statusHistory = activity == null || taskIds.isEmpty() ? Map.of()
                    : activity.findByTaskIdInOrderByOccurredAtDescIdDesc(taskIds).stream()
                            .collect(java.util.stream.Collectors.groupingBy(TaskActivity::getTaskId));
            for (TaskTimeLog log : logs) {
                Task task = log.getTask();
                matching.add(buildSessionActivity(log, task, task.getId(), task.getName(), 0L, "General", "#64748b",
                        log.getEndedAt(), sessionStatus(log, statusHistory.getOrDefault(task.getId(), List.of()))));
            }
        }
        if (tasks != null) {
            for (Task t : tasks.search(normalizedSearch, category)) {
                LocalDateTime statusTime = inferredStatusTime(t, matching);
                if (statusTime != null && !statusTime.isBefore(start) && statusTime.isBefore(end)) {
                    List<TaskActivity> fullHistory = activity == null || t.getId() == null
                            ? matching
                            : activity.findByTaskIdOrderByOccurredAtDescIdDesc(t.getId());
                    if (inferredStatusTime(t, fullHistory) != null) {
                        matching.add(buildInferredStatusActivity(t, 0L, "General", "#64748b", statusTime));
                    }
                }
            }
        }
        matching.sort(Comparator.comparing(TaskActivity::getOccurredAt).reversed()
                .thenComparing(TaskActivity::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        return deduplicateActivities(matching);
    }

    public List<TaskActivity> loadTaskPanelEvents(TaskActivity selected, Task selectedTask) {
        List<TaskActivity> events = new ArrayList<>(activity != null
                ? activity.findByTaskIdOrderByOccurredAtDescIdDesc(selected.getTaskId())
                : List.of());
        if (timeLogs != null) {
            for (TaskTimeLog log : timeLogs.findByTaskIdOrderByStartedAtDesc(selected.getTaskId())) {
                LocalDateTime endedAt = log.getEndedAt();
                events.add(buildSessionActivity(
                        log,
                        log.getTask(),
                        selected.getTaskId(),
                        selected.getTaskName(),
                        selected.getCategoryId(),
                        selected.getCategoryName(),
                        selected.getCategoryColor(),
                        endedAt != null ? endedAt : log.getStartedAt(),
                        sessionStatus(log, events)));
            }
        }
        LocalDateTime statusTime = inferredStatusTime(selectedTask, events);
        if (statusTime != null) {
            events.add(buildInferredStatusActivity(
                    selectedTask,
                    selected.getCategoryId(),
                    selected.getCategoryName(),
                    selected.getCategoryColor(),
                    statusTime));
        }
        events.sort(Comparator.comparing(TaskActivity::getOccurredAt).reversed()
                .thenComparing(TaskActivity::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        return deduplicateActivities(events);
    }

    public WorkSummary summarizeWork(String query, Long category, LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) return new WorkSummary("0m", 0, false, 0);
        String normalizedQuery = query == null ? "" : query.strip();

        Map<LocalDate, Long> totals = new HashMap<>();
        List<TimerInterval> intervals = new ArrayList<>();
        if (timeLogs != null) {
            for (TaskTimeLog log : timeLogs.findForWorkSummary(normalizedQuery, category)) {
                Map<LocalDate, Long> recordedDays = log.getDailySeconds();
                LocalDateTime end = log.getEndedAt();
                List<TimerInterval> recordedIntervals = log.getTimerIntervals();
                if (log.getDurationSeconds() == 1 && recordedIntervals != null
                        && recordedIntervals.stream().map(interval -> Duration.between(interval.start(), interval.end()))
                                .reduce(Duration.ZERO, Duration::plus).compareTo(Duration.ofSeconds(1)) < 0) {
                    LocalDateTime creditedStart = log.getStartedAt().withNano(0);
                    intervals.add(new TimerInterval(creditedStart, creditedStart.plusSeconds(1)));
                } else if (recordedIntervals != null) {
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
        }
        LocalDateTime now = LocalDateTime.now();
        boolean running = false;
        if (tasks != null) {
            for (Task task : tasks.findOpenTimerTasks(normalizedQuery, category)) {
                Map<LocalDate, Long> sessionDays = new HashMap<>(task.getTimerDailySeconds() == null
                        ? Map.of() : task.getTimerDailySeconds());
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
        }
        long seconds = elapsedSeconds(intervals, from, to);
        return new WorkSummary(seconds < 60 ? "0m" : Task.formatCompactSeconds(seconds), totals.size(), running, seconds);
    }

    public List<TaskActivity> deduplicateActivities(List<TaskActivity> items) {
        return TaskActivity.deduplicate(items);
    }

    public List<TaskActivity> groupConsecutiveSessions(List<TaskActivity> items) {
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
                        items.get(j).getStatus() == current.getStatus() &&
                        Objects.equals(items.get(j).getTaskId(), current.getTaskId()) &&
                        items.get(j).getOccurredAt() != null && current.getOccurredAt() != null &&
                        items.get(j).getOccurredAt().toLocalDate().equals(current.getOccurredAt().toLocalDate())) {
                    combinedLogs.addAll(items.get(j).getSessions());
                    j++;
                }
                if (combinedLogs.size() > 1) {
                    combinedLogs.sort(Comparator.comparing(TaskTimeLog::getStartedAt));
                    long totalSeconds = combinedLogs.stream().mapToLong(TaskTimeLog::getDurationSeconds).sum();
                    TaskActivity grouped = new TaskActivity(
                            current.getTaskId(), current.getTaskName(), current.getCategoryId(),
                            current.getCategoryName(), current.getCategoryColor(), current.getAction(),
                            current.getStatus(), current.getPreviousStatus(), current.getOccurredAt(),
                            current.getNote());
                    grouped.setId(current.getId());
                    grouped.setProgressUpdateId(current.getProgressUpdateId());
                    grouped.setSessions(combinedLogs);
                    grouped.setSessionDuration(Task.formatSeconds(totalSeconds));
                    grouped.setSessionStartedAt(combinedLogs.get(0).getStartedAt());
                    result.add(grouped);
                } else {
                    result.add(current);
                }
                i = j;
            } else {
                result.add(current);
                i++;
            }
        }
        return result;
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

    private void mergeWorkedDays(Map<LocalDate, Long> totals, Map<LocalDate, Long> sessionDays, LocalDate from, LocalDate to) {
        sessionDays.forEach((day, seconds) -> {
            if (seconds > 0 && (from == null || !day.isBefore(from)) && (to == null || !day.isAfter(to))) {
                totals.merge(day, seconds, Long::sum);
            }
        });
    }

    private TaskActivity buildSessionActivity(TaskTimeLog log, Task task, Long fallbackTaskId, String fallbackName,
                                              Long fallbackCatId, String fallbackCatName, String fallbackCatColor,
                                              LocalDateTime occurredAt, TaskStatus status) {
        Long taskId = task != null && task.getId() != null ? task.getId() : fallbackTaskId;
        String name = task != null ? task.getName() : fallbackName;
        Long catId = task != null && task.getCategory() != null && task.getCategory().getId() != null
                ? task.getCategory().getId() : fallbackCatId;
        String catName = task != null && task.getCategory() != null && task.getCategory().getName() != null
                ? task.getCategory().getName() : fallbackCatName;
        String catColor = task != null && task.getCategory() != null && task.getCategory().getColor() != null
                ? task.getCategory().getColor() : fallbackCatColor;
        TaskActivity sessionAct = new TaskActivity(
                taskId, name, catId, catName, catColor, Action.SESSION,
                status, null, occurredAt, log.getNote());
        sessionAct.setId(SYNTHETIC_SESSION_ID_BASE - (log.getId() != null ? log.getId() : 0L));
        sessionAct.setSessionDuration(log.getFormattedDuration());
        sessionAct.setSessionStartedAt(log.getStartedAt());
        sessionAct.setSessions(List.of(log));
        return sessionAct;
    }

    private TaskStatus sessionStatus(TaskTimeLog log, List<TaskActivity> events) {
        TaskStatus statusBeforeNextChange = null;
        for (TaskActivity event : events) {
            if (event.getAction() != Action.CREATED && event.getAction() != Action.STATUS_CHANGED
                    && event.getAction() != Action.COMPLETED) continue;
            if (event.getOccurredAt().isAfter(log.getStartedAt())) {
                statusBeforeNextChange = event.getPreviousStatus();
            } else if (event.getStatus() != null) {
                return event.getStatus();
            }
        }
        return statusBeforeNextChange;
    }

    private LocalDateTime inferredStatusTime(Task task, List<TaskActivity> existing) {
        if (task == null || task.getStatus() == null || task.getStatus() == TaskStatus.YET_TO_START) {
            return null;
        }
        boolean hasStatus = existing.stream().anyMatch(a ->
                Objects.equals(a.getTaskId(), task.getId()) &&
                (a.getAction() == Action.STATUS_CHANGED || a.getAction() == Action.COMPLETED) &&
                a.getStatus() == task.getStatus());
        if (hasStatus) {
            return null;
        }
        if (task.getStatus() == TaskStatus.COMPLETED && task.getCompletedAt() != null) {
            return task.getCompletedAt();
        }
        if (task.getUpdatedAt() != null) {
            return task.getUpdatedAt();
        }
        return task.getCreatedAt() != null ? task.getCreatedAt() : LocalDateTime.now();
    }

    private TaskActivity buildInferredStatusActivity(Task task, Long fallbackCatId, String fallbackCatName,
                                                     String fallbackCatColor, LocalDateTime statusTime) {
        Action actAction = task.getStatus() == TaskStatus.COMPLETED ? Action.COMPLETED : Action.STATUS_CHANGED;
        Long catId = task.getCategory() != null && task.getCategory().getId() != null
                ? task.getCategory().getId() : fallbackCatId;
        String catName = task.getCategory() != null && task.getCategory().getName() != null
                ? task.getCategory().getName() : fallbackCatName;
        String catColor = task.getCategory() != null && task.getCategory().getColor() != null
                ? task.getCategory().getColor() : fallbackCatColor;
        TaskActivity statusAct = new TaskActivity(
                task.getId(), task.getName(), catId, catName, catColor, actAction,
                task.getStatus(), TaskStatus.YET_TO_START, statusTime, task.getCompletionNote());
        statusAct.setId(SYNTHETIC_STATUS_ID_BASE - (task.getId() != null ? task.getId() : 0L));
        return statusAct;
    }
}
