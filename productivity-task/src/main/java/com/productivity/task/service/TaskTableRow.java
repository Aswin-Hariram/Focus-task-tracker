package com.productivity.task.service;

import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.enums.TaskStatus;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record TaskTableRow(Task task, TaskIteration past) {
    public static TaskTableRow current(Task task) {
        return new TaskTableRow(task, null);
    }

    public boolean historical() {
        return past != null;
    }

    public int iteration() {
        return historical() ? past.getIterationNumber() : task.getIteration();
    }

    public TaskStatus status() {
        return historical() ? TaskStatus.COMPLETED : task.getStatus();
    }

    public LocalDate plannedDate() {
        return historical() ? past.getStartedAt().toLocalDate() : task.getPlannedDate();
    }

    public LocalDateTime completedAt() {
        return historical() ? past.getCompletedAt() : task.getCompletedAt();
    }

    public String description() {
        return historical() ? past.getTaskNotes() : task.getDescription();
    }
}
