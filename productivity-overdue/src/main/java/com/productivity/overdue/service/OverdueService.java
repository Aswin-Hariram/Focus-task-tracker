package com.productivity.overdue.service;

import com.productivity.core.common.DateTimeUtils;
import com.productivity.framework.port.TaskProgressExportPort;
import com.productivity.task.entity.Task;
import com.productivity.task.service.TaskService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class OverdueService {
    private final TaskService tasks;
    private final TaskProgressExportPort progressPort;

    public OverdueService(TaskService tasks) {
        this(tasks, null);
    }

    @Autowired
    public OverdueService(TaskService tasks, @Autowired(required = false) TaskProgressExportPort progressPort) {
        this.tasks = tasks;
        this.progressPort = progressPort;
    }

    public List<OverdueTask> find(Long categoryId) {
        LocalDate today = LocalDate.now();
        List<Task> matching = tasks.overdue().stream()
                .filter(task -> categoryId == null || (task.getCategory() != null && categoryId.equals(task.getCategory().getId())))
                .toList();
        Map<Long, Integer> progressCounts = progressPort == null || matching.isEmpty()
                ? Map.of()
                : progressPort.progressCountsByTaskIds(matching.stream().map(Task::getId).toList());
        return matching.stream()
                .map(task -> new OverdueTask(
                        task,
                        DateTimeUtils.daysOverdue(task.getDeadline(), today),
                        progressCounts.getOrDefault(task.getId(), 0)))
                .toList();
    }

    public record OverdueTask(Task task, long daysOverdue, int progressCount) {
        public OverdueTask(Task task, long daysOverdue) {
            this(task, daysOverdue, 0);
        }
    }
}
