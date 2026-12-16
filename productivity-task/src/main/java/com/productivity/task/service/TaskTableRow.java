package com.productivity.task.service;

import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.enums.TaskStatus;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record TaskTableRow(Task task, TaskIteration past, Long loggedSeconds) {
    public TaskTableRow(Task task, TaskIteration past) {
        this(task, past, null);
    }

    public static TaskTableRow current(Task task) {
        return new TaskTableRow(task, null, null);
    }

    public boolean historical() {
        return past != null;
    }

    public int iteration() {
        return historical() ? past.getIterationNumber() : task.getIteration();
    }

    public TaskStatus status() {
        return historical()
                ? (past.getCompletedAt() != null ? TaskStatus.COMPLETED : TaskStatus.BLOCKED)
                : task.getStatus();
    }

    public LocalDate plannedDate() {
        return historical()
                ? (past.getPlannedDate() != null ? past.getPlannedDate() : past.getStartedAt().toLocalDate())
                : task.getPlannedDate();
    }

    public LocalDateTime completedAt() {
        return historical() ? past.getCompletedAt() : task.getCompletedAt();
    }

    public String description() {
        return historical() ? past.getTaskNotes() : task.getDescription();
    }

    public String formattedCompactTime() {
        return loggedSeconds == null ? null : Task.formatCompactSeconds(loggedSeconds);
    }
}
