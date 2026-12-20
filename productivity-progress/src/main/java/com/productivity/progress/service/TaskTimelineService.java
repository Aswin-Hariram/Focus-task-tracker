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
import java.time.LocalDate;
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
                                    List<TimelineEntry> timeline, Map<Integer, TimelineWorkSessions> workSessions,
                                    LocalDate plannedDate, LocalDate deadline) {
        public PastIterationView(int iterationNumber, LocalDateTime completedAt, String completionNote, String taskNotes,
                                 List<TimelineEntry> timeline, Map<Integer, TimelineWorkSessions> workSessions) {
            this(iterationNumber, completedAt, completionNote, taskNotes, timeline, workSessions, null, null);
        }
    }

    public record TimelineEntry(LocalDateTime time, String title, String icon, String tone,
                                String description, ProgressUpdate update, String editPath, TaskStatus status,
                                Long deletableActivityId) {}

    public record TimelineWorkSessions(List<TaskTimeLog> sessions, String total) {}

    public record IterationDetailView(
            int iterationNumber,
            boolean current,
            TaskStatus status,
            String statusLabel,
            LocalDateTime completedAt,
            LocalDate plannedDate,
            LocalDate deadline,
            boolean overdue,
            String taskNotes,
            String completionNote,
            List<TimelineEntry> timeline,
            Map<Integer, TimelineWorkSessions> workSessions,
            long loggedSeconds,
            int sessionCount) {}

    @Transactional(readOnly = true)
    public List<IterationDetailView> iterationViews(Task task, Timeline timeline) {
        Map<Integer, PastIterationView> pastByNumber = new LinkedHashMap<>();
        timeline.pastIterations().forEach(past -> pastByNumber.put(past.iterationNumber(), past));

        List<IterationDetailView> views = new ArrayList<>();
        for (int number = task.getIteration(); number >= 1; number--) {
            if (number == task.getIteration()) {
                long loggedFromLogs = sumSessionSeconds(timeline.workSessions());
                long loggedSeconds = task.getIteration() == 1
                        ? Math.max(task.getTotalTimeSpentSeconds(), loggedFromLogs)
                        : loggedFromLogs;
                views.add(new IterationDetailView(
                        number,
                        true,
                        task.getStatus(),
                        task.getStatus().getLabel(),
                        task.getCompletedAt(),
                        task.getPlannedDate(),
                        task.getDeadline(),
                        task.isOverdue(),
                        task.getDescription(),
                        task.getCompletionNote(),
                        timeline.entries(),
                        timeline.workSessions(),
                        loggedSeconds,
                        countSessions(timeline.workSessions())));
            } else {
                PastIterationView past = pastByNumber.get(number);
                LocalDateTime completedAt = past != null ? past.completedAt() : null;
                boolean completed = completedAt != null;
                List<TimelineEntry> entries = past != null ? past.timeline() : List.of();
                Map<Integer, TimelineWorkSessions> sessions = past != null ? past.workSessions() : Map.of();
                views.add(new IterationDetailView(
                        number,
                        false,
                        completed ? TaskStatus.COMPLETED : TaskStatus.BLOCKED,
                        completed ? TaskStatus.COMPLETED.getLabel() : "Closed without completion",
                        completedAt,
                        past != null ? past.plannedDate() : null,
                        past != null ? past.deadline() : null,
                        false,
                        past != null ? past.taskNotes() : null,
                        past != null ? past.completionNote() : null,
                        entries,
                        sessions,
                        sumSessionSeconds(sessions),
                        countSessions(sessions)));
            }
        }
        return List.copyOf(views);
    }

    public IterationDetailView snapshotView(IterationDetailView viewed, Task snapshot, LocalDateTime cutoff) {
        List<TimelineEntry> entries = viewed.timeline().stream()
                .filter(entry -> !entry.time().isAfter(cutoff))
                .map(entry -> new TimelineEntry(entry.time(), entry.title(), entry.icon(), entry.tone(),
                        entry.description(), entry.update(), null, entry.status(), null)).toList();
        List<TaskTimeLog> sessions = viewed.workSessions().values().stream().flatMap(group -> group.sessions().stream())
                .filter(session -> session.getStartedAt().isBefore(cutoff))
                .map(session -> session.snapshotThrough(cutoff)).toList();
        var groups = timelineWorkSessions(entries, sessions);
        TaskStatus status = snapshot != null ? snapshot.getStatus() : viewed.status();
        LocalDateTime completed = viewed.completedAt();
        if (completed != null && completed.isAfter(cutoff)) completed = null;
        return new IterationDetailView(viewed.iterationNumber(), false, status, status.getLabel(), completed,
                snapshot != null ? snapshot.getPlannedDate() : viewed.plannedDate(),
                snapshot != null ? snapshot.getDeadline() : viewed.deadline(), viewed.deadline() != null
                        && viewed.deadline().isBefore(cutoff.toLocalDate()) && status != TaskStatus.COMPLETED,
                viewed.taskNotes(), completed == null ? null : viewed.completionNote(), entries, groups,
                sumSessionSeconds(groups), countSessions(groups));
    }

    private static long sumSessionSeconds(Map<Integer, TimelineWorkSessions> workSessions) {
        if (workSessions == null || workSessions.isEmpty()) return 0L;
        return workSessions.values().stream()
                .flatMap(group -> group.sessions().stream())
                .mapToLong(TaskTimeLog::getDurationSeconds)
                .sum();
    }

    private static int countSessions(Map<Integer, TimelineWorkSessions> workSessions) {
        if (workSessions == null || workSessions.isEmpty()) return 0;
        return workSessions.values().stream()
                .mapToInt(group -> group.sessions().size())
                .sum();
    }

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
        Map<Integer, com.productivity.task.entity.TaskIteration> iterationsByNumber = new LinkedHashMap<>();
        storedIterations.forEach(iteration -> iterationsByNumber.put(iteration.getIterationNumber(), iteration));

        Map<Integer, LocalDateTime> storedIterationStarts = new LinkedHashMap<>();
        storedIterations.stream()
                .filter(iteration -> iteration.getStartedAt() != null)
                .sorted(Comparator.comparingInt(iteration -> -iteration.getIterationNumber()))
                .forEach(iteration -> storedIterationStarts.put(iteration.getIterationNumber(), iteration.getStartedAt()));

        Map<Integer, LocalDateTime> iterationStarts = new LinkedHashMap<>(storedIterationStarts);
        for (int iter = task.getIteration(); iter >= 2; iter--) {
            if (!iterationStarts.containsKey(iter)) {
                var prev = iterationsByNumber.get(iter - 1);
                if (prev != null && prev.getCompletedAt() != null) {
                    iterationStarts.put(iter, prev.getCompletedAt().plusNanos(1));
                }
            }
        }

        var timeLogs = tasks.timeLogsForTask(id);
        Map<Integer, List<TimelineEntry>> entriesByIteration = taskTimeline(task, allUpdates, taskEvents,
                iterationStarts, storedIterationStarts, iterationsByNumber).stream()
                .collect(Collectors.groupingBy(entry -> resolveEntryIteration(entry, iterationStarts, iterationsByNumber)));
        Map<Integer, List<TaskTimeLog>> sessionsByIteration = timeLogs.stream()
                .collect(Collectors.groupingBy(session -> tasks.workSessionIteration(session, iterationStarts)));

        List<PastIterationView> pastHistory = new ArrayList<>();
        for (int i = 1; i < task.getIteration(); i++) {
            var stored = iterationsByNumber.get(i);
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
                    entries, timelineWorkSessions(entries, sessionsByIteration.getOrDefault(i, List.of())),
                    stored == null ? null : stored.getPlannedDate(),
                    stored == null ? null : stored.getDeadline()));
        }

        var timeline = entriesByIteration.getOrDefault(task.getIteration(), List.of());
        return new Timeline(timeline,
                timelineWorkSessions(timeline, sessionsByIteration.getOrDefault(task.getIteration(), List.of())),
                pastHistory, progressFiles, progressLinks, timeLogs);
    }

    private int resolveEntryIteration(TimelineEntry entry, Map<Integer, LocalDateTime> iterationStarts,
                                      Map<Integer, com.productivity.task.entity.TaskIteration> iterationsByNumber) {
        if ("PROGRESS".equals(entry.tone())) {
            return entry.update().getIteration();
        }
        int resolved = timelineIteration(entry.time(), iterationStarts);
        if (Action.COMPLETED.name().equals(entry.tone())) {
            var resolvedIteration = iterationsByNumber.get(resolved);
            if (resolvedIteration == null || !entry.time().equals(resolvedIteration.getCompletedAt())) {
                return iterationsByNumber.values().stream()
                        .filter(iteration -> entry.time().equals(iteration.getCompletedAt()))
                        .mapToInt(com.productivity.task.entity.TaskIteration::getIterationNumber)
                        .findFirst().orElse(resolved);
            }
        }
        return resolved;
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
                                             Map<Integer, LocalDateTime> iterationStarts,
                                             Map<Integer, LocalDateTime> storedIterationStarts,
                                             Map<Integer, com.productivity.task.entity.TaskIteration> iterationsByNumber) {
        List<TaskActivity> taskEvents = TaskActivity.deduplicate(events.stream()
                .filter(event -> event.getAction() != Action.DELETED && event.getAction() != Action.UPDATED
                        && event.getAction() != Action.BOARD_DETAILS)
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
            int iteration = timelineIteration(event.getOccurredAt(), iterationStarts);
            if (iteration > 1 && event.getAction() == Action.COMPLETED
                    && Objects.equals(event.getOccurredAt(), iterationStarts.get(iteration))) {
                var prev = iterationsByNumber.get(iteration - 1);
                var curr = iterationsByNumber.get(iteration);
                if (prev != null && Objects.equals(event.getOccurredAt(), prev.getCompletedAt())
                        && (curr == null || !Objects.equals(event.getOccurredAt(), curr.getCompletedAt()))) {
                    iteration = iteration - 1;
                }
            }
            String description = activityDescription(event);
            if (event.getAction() == Action.COMPLETED && (description == null || description.isBlank())) {
                if (Objects.equals(event.getOccurredAt(), task.getCompletedAt())) {
                    description = task.getCompletionNote();
                } else {
                    var storedIter = iterationsByNumber.get(iteration);
                    if (storedIter != null && storedIter.getCompletionNote() != null) {
                        description = storedIter.getCompletionNote();
                    }
                }
            }
            ProgressUpdate update = standaloneUpdates.remove(event.getProgressUpdateId());
            boolean iterationCreated = iteration > 1 && event.getAction() == Action.STATUS_CHANGED
                    && event.getStatus() == TaskStatus.YET_TO_START
                    && event.getOccurredAt().equals(storedIterationStarts.get(iteration));
            String title = iterationCreated ? "Iteration " + iteration + " created" : event.getSummary();
            Action tone = iterationCreated ? Action.CREATED : event.getAction();
            String content = update == null ? (iterationCreated ? null : description) : update.getDescription();
            boolean currentIterationDeletable = iteration == task.getIteration()
                    && !iterationCreated && event.isTimelineDeletable(task);
            timeline.add(new TimelineEntry(event.getOccurredAt(), title, tone.getIcon(),
                    tone.name(), title.equals(content) && iterationCreated ? null : content, update,
                    event.getAction() == Action.RESTORED ? null : progressPath + "activity/" + event.getId() + "/edit",
                    event.getAction() == Action.COMPLETED ? TaskStatus.COMPLETED
                            : event.getAction() == Action.STATUS_CHANGED ? event.getStatus() : null,
                    currentIterationDeletable ? event.getId() : null));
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
        storedIterationStarts.forEach((iteration, startedAt) -> {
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
            case COMPLETED, ROLLBACK -> event.getNote();
            case STATUS_CHANGED -> event.getNote() != null && !event.getNote().isBlank()
                    ? event.getNote()
                    : event.getPreviousStatus() == null ? null : "From " + event.getPreviousStatus().getLabel();
            default -> null;
        };
    }

}
