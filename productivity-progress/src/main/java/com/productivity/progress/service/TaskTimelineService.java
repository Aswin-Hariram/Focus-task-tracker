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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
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

    public record PastIterationView(int iterationNumber, LocalDateTime completedAt, String completionNote, String taskNotes,
                                    List<TimelineEntry> timeline, Map<Integer, TimelineWorkSessions> workSessions) {}

    public record TimelineEntry(LocalDateTime time, String title, String icon, String tone,
                                String description, ProgressUpdate update, String editPath, TaskStatus status,
                                Long deletableActivityId) {}

    public record TimelineWorkSessions(List<TaskTimeLog> sessions, String total) {}

    @Transactional(readOnly = true)
    public Timeline forTask(Task task) {
        Long id = task.getId();
        var allUpdates = progress.forTask(id);
        List<TaskActivity> taskEvents = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id);
        Map<Long, java.util.List<Attachment>> progressFiles = new LinkedHashMap<>();
        Map<Long, List<ReferenceLink>> progressLinks = new LinkedHashMap<>();
        if (!allUpdates.isEmpty()) {
            Map<Long, List<Attachment>> filesByProgress = attachments.allFilesForTask(id).stream()
                    .filter(file -> file.getProgressUpdateId() != null)
                    .collect(Collectors.groupingBy(Attachment::getProgressUpdateId));
            Map<Long, List<ReferenceLink>> linksByProgress = attachments.findAllLinksForTask(id).stream()
                    .filter(link -> link.getProgressUpdateId() != null)
                    .collect(Collectors.groupingBy(ReferenceLink::getProgressUpdateId));
            allUpdates.forEach(update -> {
                progressFiles.put(update.getId(), filesByProgress.getOrDefault(update.getId(), List.of()));
                progressLinks.put(update.getId(), linksByProgress.getOrDefault(update.getId(), List.of()));
            });
        }

        var storedIterations = tasks.iterationsForTask(id);
        Map<Integer, LocalDateTime> iterationStarts = new LinkedHashMap<>();
        storedIterations.stream()
                .filter(iteration -> iteration.getStartedAt() != null)
                .sorted(Comparator.comparingInt(iteration -> -iteration.getIterationNumber()))
                .forEach(iteration -> iterationStarts.put(iteration.getIterationNumber(), iteration.getStartedAt()));

        var timeLogs = tasks.timeLogsForTask(id);
        Map<Integer, List<TimelineEntry>> entriesByIteration = taskTimeline(task, allUpdates, taskEvents, iterationStarts).stream()
                .collect(Collectors.groupingBy(entry -> "PROGRESS".equals(entry.tone())
                        ? entry.update().getIteration()
                        : timelineIteration(entry.time(), iterationStarts)));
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
                        Action.COMPLETED.name(), completionNote, null, null, TaskStatus.COMPLETED, null));
                entries.sort(Comparator.comparing(TimelineEntry::time).reversed());
            }
            pastHistory.add(new PastIterationView(i, completedAt, completionNote, stored == null ? null : stored.getTaskNotes(),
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
                        && !session.getStartedAt().isAfter(entry.time());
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

    private List<TimelineEntry> taskTimeline(Task task, List<ProgressUpdate> updates, List<TaskActivity> events,
                                             Map<Integer, LocalDateTime> iterationStarts) {
        List<TaskActivity> taskEvents = TaskActivity.deduplicate(events.stream()
                .filter(event -> event.getAction() != Action.DELETED && event.getAction() != Action.UPDATED)
                // Recovered starts have no previous status. Only recorded transitions start rework.
                .filter(event -> !(event.getAction() == Action.STATUS_CHANGED
                        && event.getStatus() == TaskStatus.IN_PROGRESS && event.getPreviousStatus() == null
                        && event.getProgressUpdateId() == null && timelineIteration(event.getOccurredAt(), iterationStarts) > 1))
                .toList());

        List<TimelineEntry> timeline = new ArrayList<>();
        Map<Long, ProgressUpdate> standaloneUpdates = new LinkedHashMap<>();
        updates.forEach(update -> standaloneUpdates.put(update.getId(), update));
        String progressPath = "/tasks/" + task.getId() + "/progress/";

        for (TaskActivity event : taskEvents) {
            String description = activityDescription(event);
            if (event.getAction() == Action.COMPLETED && (description == null || description.isBlank())
                    && Objects.equals(event.getOccurredAt(), task.getCompletedAt())) {
                description = task.getCompletionNote();
            }
            ProgressUpdate update = standaloneUpdates.remove(event.getProgressUpdateId());
            int iteration = timelineIteration(event.getOccurredAt(), iterationStarts);
            boolean iterationCreated = iteration > 1 && event.getAction() == Action.STATUS_CHANGED
                    && event.getStatus() == TaskStatus.YET_TO_START
                    && event.getOccurredAt().equals(iterationStarts.get(iteration));
            String title = iterationCreated ? "Iteration " + iteration + " created" : event.getSummary();
            Action tone = iterationCreated ? Action.CREATED : event.getAction();
            String content = update == null ? (iterationCreated ? null : description) : update.getDescription();
            timeline.add(new TimelineEntry(event.getOccurredAt(), title, tone.getIcon(),
                    tone.name(), title.equals(content) && iterationCreated ? null : content, update,
                    event.getAction() == Action.RESTORED ? null : progressPath + "activity/" + event.getId() + "/edit",
                    event.getAction() == Action.COMPLETED ? TaskStatus.COMPLETED
                            : event.getAction() == Action.STATUS_CHANGED ? event.getStatus() : null,
                    !iterationCreated && event.isTimelineDeletable(task) ? event.getId() : null));
        }
        if (task.getCreatedAt() != null
                && taskEvents.stream().noneMatch(event -> event.getAction() == Action.CREATED)) {
            timeline.add(new TimelineEntry(task.getCreatedAt(), Action.CREATED.getTitle(),
                    Action.CREATED.getIcon(), Action.CREATED.name(), "Created in " + task.getCategory().getName(), null,
                    progressPath + "event/CREATED/edit", null, null));
        }
        if (task.getCompletedAt() != null && taskEvents.stream().noneMatch(event ->
                event.getAction() == Action.COMPLETED && event.getOccurredAt().equals(task.getCompletedAt()))) {
            timeline.add(new TimelineEntry(task.getCompletedAt(), Action.COMPLETED.getTitle(),
                    Action.COMPLETED.getIcon(), Action.COMPLETED.name(), task.getCompletionNote(), null,
                    progressPath + "event/COMPLETED/edit", TaskStatus.COMPLETED, null));
        }
        for (ProgressUpdate update : standaloneUpdates.values()) {
            timeline.add(new TimelineEntry(update.getRecordedAt(), "Progress update",
                    "message-square", "PROGRESS", update.getDescription(), update, progressPath + update.getId() + "/edit", null, null));
        }
        iterationStarts.forEach((iteration, startedAt) -> {
            if (iteration > 1 && timeline.stream().noneMatch(entry -> startedAt.equals(entry.time())
                    && entry.status() == TaskStatus.YET_TO_START && Action.CREATED.name().equals(entry.tone()))) {
                timeline.add(new TimelineEntry(startedAt, "Iteration " + iteration + " created", Action.CREATED.getIcon(),
                        Action.CREATED.name(), null, null, null, TaskStatus.YET_TO_START, null));
            }
        });
        timeline.sort(Comparator.comparing(TimelineEntry::time).reversed());
        return timeline;
    }

    private String activityDescription(TaskActivity event) {
        return switch (event.getAction()) {
            case CREATED -> "Created in " + event.getCategoryName();
            case COMPLETED -> event.getNote();
            case STATUS_CHANGED -> event.getNote() != null && !event.getNote().isBlank()
                    ? event.getNote()
                    : event.getPreviousStatus() == null ? null : "From " + event.getPreviousStatus().getLabel();
            default -> null;
        };
    }

}
