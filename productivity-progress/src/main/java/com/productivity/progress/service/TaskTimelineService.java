package com.productivity.progress.service;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.service.TaskService;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskTimelineService {
    private final TaskService tasks;
    private final ProgressService progress;
    private final AttachmentService attachments;
    private final TaskActivityRepository activity;

    public TaskTimelineService(TaskService tasks, ProgressService progress, AttachmentService attachments,
                               TaskActivityRepository activity) {
        this.tasks = tasks;
        this.progress = progress;
        this.attachments = attachments;
        this.activity = activity;
    }

    public record Timeline(List<TimelineEntry> entries, Map<Integer, TimelineWorkSessions> workSessions,
                           List<PastIterationView> pastIterations, Map<Long, List<Attachment>> progressFiles,
                           Map<Long, List<ReferenceLink>> progressLinks, List<TaskTimeLog> timeLogs) {}

    public record PastIterationView(int iterationNumber, LocalDateTime completedAt, String completionNote,
                                    List<TimelineEntry> timeline, Map<Integer, TimelineWorkSessions> workSessions) {}

    public record TimelineEntry(LocalDateTime time, String title, String icon, String tone,
                                String description, ProgressUpdate update, String editPath, TaskStatus status) {}

    public record TimelineWorkSessions(List<TaskTimeLog> sessions, String total) {}

    @Transactional(readOnly = true)
    public Timeline forTask(Task task) {
        Long id = task.getId();
        var allUpdates = progress.forTask(id);
        List<TaskActivity> taskEvents = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id);
        Map<Long, java.util.List<Attachment>> progressFiles = new LinkedHashMap<>();
        Map<Long, List<ReferenceLink>> progressLinks = new LinkedHashMap<>();
        allUpdates.forEach(update -> {
            progressFiles.put(update.getId(), attachments.filesForProgress(update.getId()));
            progressLinks.put(update.getId(), attachments.linksForProgress(update.getId()));
        });

        var storedIterations = tasks.iterationsForTask(id);
        Map<Integer, LocalDateTime> iterationStarts = new LinkedHashMap<>();
        storedIterations.stream()
                .filter(iteration -> iteration.getStartedAt() != null)
                .sorted(Comparator.comparingInt(iteration -> -iteration.getIterationNumber()))
                .forEach(iteration -> iterationStarts.put(iteration.getIterationNumber(), iteration.getStartedAt()));

        Map<Integer, List<TimelineEntry>> entriesByIteration = taskTimeline(task, allUpdates, taskEvents).stream()
                .collect(Collectors.groupingBy(entry -> "PROGRESS".equals(entry.tone())
                        ? entry.update().getIteration()
                        : timelineIteration(entry.time(), iterationStarts)));
        var timeLogs = tasks.timeLogsForTask(id);
        Map<Integer, List<TaskTimeLog>> sessionsByIteration = timeLogs.stream()
                .collect(Collectors.groupingBy(session -> timelineIteration(session.getStartedAt(), iterationStarts)));

        List<PastIterationView> pastHistory = new ArrayList<>();
        for (int i = 1; i < task.getIteration(); i++) {
            final int iterationNumber = i;
            var stored = storedIterations.stream()
                    .filter(iteration -> iteration.getIterationNumber() == iterationNumber).findFirst().orElse(null);
            LocalDateTime completedAt = stored == null ? null : stored.getCompletedAt();
            String completionNote = stored == null ? null : stored.getCompletionNote();
            List<TimelineEntry> entries = new ArrayList<>(entriesByIteration.getOrDefault(i, List.of()));
            if (completedAt != null && entries.stream().noneMatch(entry ->
                    Action.COMPLETED.name().equals(entry.tone()) && completedAt.equals(entry.time()))) {
                entries.add(new TimelineEntry(completedAt, Action.COMPLETED.getTitle(), Action.COMPLETED.getIcon(),
                        Action.COMPLETED.name(), null, null, null, TaskStatus.COMPLETED));
                entries.sort(Comparator.comparing(TimelineEntry::time).reversed());
            }
            pastHistory.add(new PastIterationView(i, completedAt, completionNote,
                    entries, timelineWorkSessions(entries, sessionsByIteration.getOrDefault(i, List.of()))));
        }

        var timeline = entriesByIteration.getOrDefault(task.getIteration(), List.of());
        return new Timeline(timeline,
                timelineWorkSessions(timeline, sessionsByIteration.getOrDefault(task.getIteration(), List.of())),
                pastHistory, progressFiles, progressLinks, timeLogs);
    }

    private int timelineIteration(LocalDateTime time, Map<Integer, LocalDateTime> iterationStarts) {
        return iterationStarts.entrySet().stream()
                .filter(iteration -> !time.isBefore(iteration.getValue()))
                .map(Map.Entry::getKey).findFirst().orElse(1);
    }

    private Map<Integer, TimelineWorkSessions> timelineWorkSessions(List<TimelineEntry> timeline, List<TaskTimeLog> timeLogs) {
        Map<Integer, List<TaskTimeLog>> grouped = new LinkedHashMap<>();
        for (TaskTimeLog session : timeLogs) {
            int position = 0;
            for (TimelineEntry entry : timeline) {
                boolean milestone = entry.status() != null || Action.CREATED.name().equals(entry.tone());
                boolean completionDuringSession = entry.status() == TaskStatus.COMPLETED
                        && session.getStartedAt().isBefore(entry.time());
                if (milestone && !completionDuringSession && !entry.time().isAfter(session.getEndedAt())) break;
                position++;
            }
            grouped.computeIfAbsent(position, unused -> new ArrayList<>()).add(session);
        }
        Map<Integer, TimelineWorkSessions> cards = new LinkedHashMap<>();
        grouped.forEach((position, sessions) -> {
            sessions.sort(Comparator.comparing(TaskTimeLog::getStartedAt));
            long total = sessions.stream().mapToLong(TaskTimeLog::getDurationSeconds).sum();
            cards.put(position, new TimelineWorkSessions(List.copyOf(sessions), Task.formatSeconds(total)));
        });
        return cards;
    }

    private List<TimelineEntry> taskTimeline(Task task, List<ProgressUpdate> updates, List<TaskActivity> events) {
        List<TaskActivity> taskEvents = deduplicateTaskActivities(
                events.stream().filter(event -> event.getAction() != Action.DELETED).toList());

        List<TimelineEntry> timeline = new ArrayList<>();
        Map<Long, ProgressUpdate> standaloneUpdates = new LinkedHashMap<>();
        updates.forEach(update -> standaloneUpdates.put(update.getId(), update));
        String progressPath = "/tasks/" + task.getId() + "/progress/";

        for (TaskActivity event : taskEvents) {
            String description = activityDescription(event);
            ProgressUpdate update = standaloneUpdates.remove(event.getProgressUpdateId());
            timeline.add(new TimelineEntry(event.getOccurredAt(), event.getSummary(), event.getAction().getIcon(),
                    event.getAction().name(), update == null ? description : update.getDescription(), update,
                    progressPath + "activity/" + event.getId() + "/edit",
                    event.getAction() == Action.COMPLETED ? TaskStatus.COMPLETED
                            : event.getAction() == Action.STATUS_CHANGED ? event.getStatus() : null));
        }
        if (task.getCreatedAt() != null
                && taskEvents.stream().noneMatch(event -> event.getAction() == Action.CREATED)) {
            timeline.add(new TimelineEntry(task.getCreatedAt(), Action.CREATED.getTitle(),
                    Action.CREATED.getIcon(), Action.CREATED.name(), "Created in " + task.getCategory().getName(), null,
                    progressPath + "event/CREATED/edit", null));
        }
        if (task.getCompletedAt() != null && taskEvents.stream().noneMatch(event ->
                event.getAction() == Action.COMPLETED && event.getOccurredAt().equals(task.getCompletedAt()))) {
            timeline.add(new TimelineEntry(task.getCompletedAt(), Action.COMPLETED.getTitle(),
                    Action.COMPLETED.getIcon(), Action.COMPLETED.name(), task.getCompletionNote(), null,
                    progressPath + "event/COMPLETED/edit", TaskStatus.COMPLETED));
        }
        for (ProgressUpdate update : standaloneUpdates.values()) {
            timeline.add(new TimelineEntry(update.getRecordedAt(), "Progress update",
                    "message-square", "PROGRESS", update.getDescription(), update, progressPath + update.getId() + "/edit", null));
        }
        timeline.sort(Comparator.comparing(TimelineEntry::time).reversed());
        return timeline;
    }

    private String activityDescription(TaskActivity event) {
        return switch (event.getAction()) {
            case CREATED -> "Created in " + event.getCategoryName();
            case COMPLETED -> event.getNote();
            case STATUS_CHANGED -> event.getPreviousStatus() == null ? null : "From " + event.getPreviousStatus().getLabel();
            default -> null;
        };
    }

    private List<TaskActivity> deduplicateTaskActivities(List<TaskActivity> items) {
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

}
