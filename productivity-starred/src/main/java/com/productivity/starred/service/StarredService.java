package com.productivity.starred.service;

import com.productivity.task.entity.Task;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class StarredService {
    private final TaskService tasks;

    public StarredService(TaskService tasks) {
        this.tasks = tasks;
    }

    public List<Task> find(Long categoryId, Priority priority, TaskStatus status, String sort) {
        Comparator<Task> comparator = switch (sort == null ? "recent" : sort) {
            case "priority" -> Comparator.comparing(Task::getPriority, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Task::getStarredAt, Comparator.nullsLast(Comparator.reverseOrder()));
            case "due" -> Comparator.comparing(Task::getDeadline, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(Task::getStarredAt, Comparator.nullsLast(Comparator.reverseOrder()));
            case "progress" -> Comparator.comparingInt(StarredService::progressPercent).reversed()
                    .thenComparing(Task::getStarredAt, Comparator.nullsLast(Comparator.reverseOrder()));
            case "name" -> Comparator.comparing(t -> t.getName() == null ? "" : t.getName().toLowerCase(java.util.Locale.ROOT));
            default -> Comparator.comparing(Task::getStarredAt, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Task::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()));
        };

        return tasks.starred().stream()
                .filter(task -> categoryId == null || (task.getCategory() != null && categoryId.equals(task.getCategory().getId())))
                .filter(task -> priority == null || priority == task.getPriority())
                .filter(task -> status == null || status == task.getStatus())
                .sorted(comparator)
                .toList();
    }

    public List<Task> findAll() {
        return tasks.starred();
    }

    public Task toggleStar(Long taskId) {
        return tasks.toggleStar(taskId);
    }

    public Task unstar(Long taskId) {
        return tasks.setStarred(taskId, false);
    }

    public static int progressPercent(Task task) {
        if (task == null || task.getStatus() == null) {
            return 0;
        }
        return switch (task.getStatus()) {
            case COMPLETED -> 100;
            case IN_PROGRESS -> 50;
            case YET_TO_START, BLOCKED -> 0;
        };
    }
}
