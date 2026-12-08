package com.productivity.task.service;

import com.productivity.framework.port.TaskAttachmentExportPort;
import com.productivity.framework.port.TaskAttachmentExportPort.AttachmentItem;
import com.productivity.framework.port.TaskAttachmentExportPort.LinkItem;
import com.productivity.framework.port.TaskProgressExportPort;
import com.productivity.framework.port.TaskProgressExportPort.ProgressItem;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskIterationRepository;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads task graphs and batched child records (eliminating 6N+1 queries during multi-task exports).
 */
@Service
@Transactional(readOnly = true)
public class TaskExportData {
    private static final Comparator<Task> EXPORT_ORDER = Comparator
            .comparing(Task::isArchived)
            .thenComparing(Task::getPlannedDate, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(Task::getBoardPosition, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Task::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    private final TaskService tasks;
    private final TaskRepository taskRepository;
    private final TaskProgressExportPort progressPort;
    private final TaskActivityRepository activity;
    private final TaskIterationRepository iterations;
    private final TaskTimeLogRepository timeLogs;
    private final TaskAttachmentExportPort attachmentPort;

    public TaskExportData(
            TaskService tasks,
            TaskRepository taskRepository,
            TaskProgressExportPort progressPort,
            TaskActivityRepository activity,
            TaskIterationRepository iterations,
            TaskTimeLogRepository timeLogs,
            TaskAttachmentExportPort attachmentPort) {
        this.tasks = tasks;
        this.taskRepository = taskRepository;
        this.progressPort = progressPort;
        this.activity = activity;
        this.iterations = iterations;
        this.timeLogs = timeLogs;
        this.attachmentPort = attachmentPort;
    }

    public List<Task> task(Long id) {
        return List.of(tasks.get(id));
    }

    public List<Task> allTasks() {
        return taskRepository.findAll(Sort.by("id")).stream()
                .sorted(EXPORT_ORDER)
                .toList();
    }

    public List<Task> completed(String query, Long category, LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("Completion end date cannot be before the start date");
        }
        return tasks.completed(query, category, from, to);
    }

    public Details details(Long id) {
        return detailsByTaskIds(List.of(id)).getOrDefault(
                id,
                new Details(List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
    }

    public Map<Long, Details> detailsByTaskIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<ProgressItem>> progressMap = progressPort.progressByTaskIds(ids);
        Map<Long, List<TaskActivity>> activityMap = activity.findByTaskIdInOrderByOccurredAtDescIdDesc(ids).stream()
                .collect(Collectors.groupingBy(TaskActivity::getTaskId));
        Map<Long, List<TaskIteration>> iterationMap = iterations.findByTaskIdInOrderByIterationNumberAsc(ids).stream()
                .collect(Collectors.groupingBy(item -> item.getTask().getId()));
        Map<Long, List<TaskTimeLog>> timeLogMap = timeLogs.findByTaskIdInOrderByStartedAtDesc(ids).stream()
                .collect(Collectors.groupingBy(item -> item.getTask().getId()));
        Map<Long, List<LinkItem>> linkMap = attachmentPort.linksByTaskIds(ids);
        Map<Long, List<AttachmentItem>> attachmentMap = attachmentPort.attachmentsByTaskIds(ids);

        Map<Long, Details> result = new LinkedHashMap<>();
        for (Long id : ids) {
            result.put(id, new Details(
                    progressMap.getOrDefault(id, List.of()),
                    activityMap.getOrDefault(id, List.of()),
                    iterationMap.getOrDefault(id, List.of()),
                    timeLogMap.getOrDefault(id, List.of()),
                    linkMap.getOrDefault(id, List.of()),
                    attachmentMap.getOrDefault(id, List.of())
            ));
        }
        return result;
    }

    public record Details(
            List<ProgressItem> progress,
            List<TaskActivity> events,
            List<TaskIteration> iterations,
            List<TaskTimeLog> timeLogs,
            List<LinkItem> links,
            List<AttachmentItem> attachments) {}
}
