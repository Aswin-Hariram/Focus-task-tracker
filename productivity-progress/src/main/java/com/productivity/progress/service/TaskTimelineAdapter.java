package com.productivity.progress.service;

import com.productivity.framework.port.TaskProgressExportPort;
import com.productivity.framework.port.TaskTimelinePort;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.service.TaskService;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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

    public TaskTimelineAdapter(
            TaskService tasks,
            TaskTimelineService taskTimelines,
            ProgressUpdateRepository progressRepository) {
        this.tasks = tasks;
        this.taskTimelines = taskTimelines;
        this.progressRepository = progressRepository;
    }

    @Override
    public void populateTaskDetailTimeline(Long taskId, Model model) {
        Task task = tasks.get(taskId);
        var timeline = taskTimelines.forTask(task);
        model.addAttribute("taskTimeline", timeline);
        model.addAttribute("progressForm", new ProgressUpdate());
        model.addAttribute("timeLogs", timeline.timeLogs());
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
