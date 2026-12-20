package com.productivity.progress.service;

import com.productivity.attachment.service.AttachmentService;
import com.productivity.framework.port.TaskProgressExportPort;
import com.productivity.framework.port.TaskTimelinePort;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.service.TaskService;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;

/**
 * Adapter exposing task timelines and batched progress export data to sibling modules via framework ports.
 */
@Service
@Transactional(readOnly = true)
public class TaskTimelineAdapter implements TaskTimelinePort, TaskProgressExportPort {
    private final TaskService tasks;
    private final TaskTimelineService taskTimelines;
    private final ProgressUpdateRepository progressRepository;
    private final AttachmentService attachments;
    private final TaskActivityRepository activityRepository;

    public TaskTimelineAdapter(
            TaskService tasks,
            TaskTimelineService taskTimelines,
            ProgressUpdateRepository progressRepository,
            @Autowired(required = false) AttachmentService attachments,
            @Autowired(required = false) TaskActivityRepository activityRepository) {
        this.tasks = tasks;
        this.taskTimelines = taskTimelines;
        this.progressRepository = progressRepository;
        this.attachments = attachments;
        this.activityRepository = activityRepository;
    }

    @Override
    public void populateTaskDetailTimeline(Long taskId, Model model) {
        Task task = tasks.get(taskId);
        populateTaskDetailTimeline(task, task.getIteration(), model);
    }

    @Override
    public void populateTaskDetailTimeline(Long taskId, int selectedIteration, Model model) {
        populateTaskDetailTimeline(tasks.get(taskId), selectedIteration, model);
    }

    private void populateTaskDetailTimeline(Task task, int selectedIteration, Model model) {
        var timeline = taskTimelines.forTask(task);
        model.addAttribute("taskTimeline", timeline);
        model.addAttribute("progressForm", new ProgressUpdate());
        model.addAttribute("timeLogs", timeline.timeLogs());

        List<TaskTimelineService.IterationDetailView> views = taskTimelines.iterationViews(task, timeline);
        int resolvedSelected = Math.max(1, Math.min(selectedIteration, task.getIteration()));
        TaskTimelineService.IterationDetailView viewed = views.stream()
                .filter(view -> view.iterationNumber() == resolvedSelected)
                .findFirst()
                .orElseGet(() -> views.get(0));
        List<TaskTimelineService.IterationDetailView> others = views.stream()
                .filter(view -> view.iterationNumber() != resolvedSelected)
                .toList();

        if (model.getAttribute("taskBoardCutoff") instanceof LocalDateTime cutoff
                && model.getAttribute("taskBoardSnapshot") instanceof Task snapshot
                && snapshot.getIteration() == resolvedSelected) {
            viewed = taskTimelines.snapshotView(viewed, snapshot, cutoff);
            others = List.of();
        }
        model.addAttribute("viewedIteration", viewed);
        model.addAttribute("viewedReminders", viewed.timeline().stream()
                .filter(entry -> entry.update() != null && entry.update().getReminder() != null
                        && !entry.update().getReminder().isBlank())
                .toList());
        model.addAttribute("otherIterations", others);
        model.addAttribute("viewingCurrentIteration", viewed.current());
        model.addAttribute("viewingPastIteration", !viewed.current());
        model.addAttribute("viewedTimerLoggedSeconds", viewed.loggedSeconds());
        model.addAttribute("viewedTimerSessionCount", viewed.sessionCount());
    }

    @Override
    public IterationImpact previewIterationRemoval(Long id, int retainThrough, boolean exact, LocalDateTime cutoff) {
        Task task = tasks.get(id);
        java.util.function.IntPredicate removed = owner -> exact ? owner == retainThrough : owner > retainThrough;
        var iterations = tasks.iterationsForTask(id);
        var starts = tasks.iterationStartMap(id);
        var fileStarts = tasks.attachmentIterationStartMap(id);
        var sessions = tasks.timeLogsForTask(id);
        var updates = progressRepository.findByTaskIdOrderByRecordedAtDesc(id);
        var files = attachments.allFilesForTask(id);
        var links = attachments.findAllLinksForTask(id);
        var events = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(id);
        var removedUpdates = updates.stream().filter(update -> removed.test(update.getIteration()))
                .map(ProgressUpdate::getId).collect(java.util.stream.Collectors.toSet());
        var removedSessions = sessions.stream()
                .filter(session -> removed.test(tasks.workSessionIteration(session, starts))).toList();
        int removedFiles = (int) files.stream().filter(file -> file.getProgressUpdateId() != null
                ? removedUpdates.contains(file.getProgressUpdateId())
                : removed.test(attachmentIteration(file.getIterationNumber(), file.getCreatedAt(), task.getIteration(), fileStarts))).count();
        int removedLinks = (int) links.stream().filter(link -> link.getProgressUpdateId() != null
                ? removedUpdates.contains(link.getProgressUpdateId())
                : removed.test(attachmentIteration(link.getIterationNumber(), link.getCreatedAt(), task.getIteration(), fileStarts))).count();

        StringBuilder revision = new StringBuilder().append(id).append(':').append(retainThrough).append(':').append(exact)
                .append(':').append(task.getIteration()).append(':').append(task.getUpdatedAt());
        iterations.forEach(item -> revision.append("|i:").append(item.getId()).append(':').append(item.getUpdatedAt()));
        sessions.forEach(item -> revision.append("|s:").append(item.getId()).append(':').append(item.getUpdatedAt()));
        updates.forEach(item -> revision.append("|u:").append(item.getId()).append(':').append(item.getUpdatedAt()));
        files.forEach(item -> revision.append("|f:").append(item.getId()).append(':').append(item.getUpdatedAt()));
        links.forEach(item -> revision.append("|l:").append(item.getId()).append(':').append(item.getUpdatedAt()));
        events.forEach(item -> revision.append("|a:").append(item.getId()).append(':').append(item.getOccurredAt())
                .append(':').append(item.getAction()).append(':').append(item.getStatus())
                .append(':').append(item.getPreviousStatus()).append(':').append(item.getProgressUpdateId())
                .append(':').append(java.util.Objects.hashCode(item.getNote())));
        return new IterationImpact(java.util.UUID.nameUUIDFromBytes(
                revision.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(),
                task.getIteration(), removedSessions.size(), removedSessions.stream().mapToLong(item -> item.getDurationSeconds()).sum(),
                removedUpdates.size(), removedFiles, removedLinks,
                (int) sessions.stream().filter(session -> tasks.workSessionIteration(session, starts) == retainThrough)
                        .filter(session -> cutoff == null || session.getEndedAt().isAfter(cutoff)).count(),
                (int) updates.stream().filter(update -> update.getIteration() == retainThrough)
                        .filter(update -> cutoff == null || update.getRecordedAt().isAfter(cutoff)).count());
    }

    private int attachmentIteration(Integer explicit, LocalDateTime addedAt, int current, Map<Integer, LocalDateTime> starts) {
        if (explicit != null && explicit >= 1) return Math.min(explicit, current);
        if (addedAt == null || starts.isEmpty()) return current;
        return starts.entrySet().stream().filter(entry -> !addedAt.isBefore(entry.getValue()))
                .mapToInt(Map.Entry::getKey).max().orElse(1);
    }

    @Override
    @Transactional
    public void deleteIterationProgress(Long taskId, int deletedIteration) throws IOException {
        List<ProgressUpdate> all = progressRepository.findByTaskIdOrderByRecordedAtDesc(taskId);
        List<ProgressUpdate> toDelete = new ArrayList<>();
        List<ProgressUpdate> toShift = new ArrayList<>();
        for (ProgressUpdate update : all) {
            if (update.getIteration() == deletedIteration) {
                if (attachments != null) {
                    attachments.deleteAllForProgress(update.getId());
                }
                toDelete.add(update);
            } else if (update.getIteration() > deletedIteration) {
                update.setIteration(update.getIteration() - 1);
                toShift.add(update);
            }
        }
        if (!toDelete.isEmpty()) {
            progressRepository.deleteAll(toDelete);
        }
        if (!toShift.isEmpty()) {
            progressRepository.saveAll(toShift);
        }
        progressRepository.flush();
    }

    @Override
    @Transactional
    public void syncIterationCompletionNote(Long taskId, int iterationNumber, LocalDateTime completedAt, String completionNote) {
        if (taskId == null) return;
        String normalized = completionNote == null || completionNote.isBlank() ? "" : completionNote.trim();
        if (activityRepository != null) {
            for (TaskActivity event : activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId)) {
                if (event.getAction() == TaskActivity.Action.COMPLETED
                        && event.getProgressUpdateId() != null
                        && (completedAt == null || completedAt.equals(event.getOccurredAt()))) {
                    var match = progressRepository.findById(event.getProgressUpdateId())
                            .filter(update -> completedAt != null || update.getIteration() == iterationNumber);
                    if (match.isPresent()) {
                        ProgressUpdate update = match.get();
                        update.setDescription(normalized);
                        progressRepository.save(update);
                        return;
                    }
                }
            }
        }
        for (ProgressUpdate update : progressRepository.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, iterationNumber)) {
            if (completedAt != null && completedAt.equals(update.getRecordedAt())) {
                update.setDescription(normalized);
                progressRepository.save(update);
                break;
            }
        }
    }

    @Override
    public Map<Long, Integer> progressCountsByTaskIds(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> counts = new LinkedHashMap<>();
        for (ProgressUpdateRepository.TaskCount row : progressRepository.countByTaskIds(taskIds)) {
            if (row.getTaskId() != null) {
                counts.put(row.getTaskId(), Math.toIntExact(row.getTotal()));
            }
        }
        return counts;
    }

    @Override
    public Map<Long, List<ProgressItem>> progressByTaskIds(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Map.of();
        }
        return progressRepository.findByTaskIdInOrderByRecordedAtDesc(taskIds).stream()
                .map(item -> new ProgressItem(
                        item.getId(),
                        item.getTask().getId(),
                        item.getIteration(),
                        item.getRecordedAt(),
                        item.getDescription(),
                        item.getReminder(),
                        item.getCreatedAt(),
                        item.getUpdatedAt()))
                .collect(Collectors.groupingBy(ProgressItem::taskId, LinkedHashMap::new, Collectors.toList()));
    }
}
