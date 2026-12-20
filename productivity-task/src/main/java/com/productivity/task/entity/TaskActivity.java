package com.productivity.task.entity;

import com.productivity.task.enums.TaskStatus;
import jakarta.persistence.*;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Entity
@Table(name = "task_activity")
public class TaskActivity {
    public enum Action {
        CREATED("Created", "Task created", "plus"),
        COMPLETED("Completed", "Marked as completed", "check-circle"),
        STATUS_CHANGED("Status changed", "Status changed", "arrow"),
        UPDATED("Updated", "Task updated", "edit"),
        BOARD_DETAILS("Board details", "Board details changed", "edit"),
        ROLLBACK("Rollback", "Board rollback", "history"),
        ARCHIVED("Archived", "Task archived", "layers"),
        UNARCHIVED("Unarchived", "Task unarchived", "history"),
        ROLLOVER_STOPPED("Rollover stopped", "Stopped carrying over", "history"),
        ROLLOVER_RESUMED("Rollover resumed", "Resumed carrying over", "history"),
        DELETED("Deleted", "Task deleted", "trash"),
        RESTORED("Restored", "Task restored", "history"),
        SESSION("Work session", "Work session", "layers");

        private final String label;
        private final String title;
        private final String icon;

        Action(String label, String title, String icon) {
            this.label = label;
            this.title = title;
            this.icon = icon;
        }

        public String getLabel() { return label; }
        public String getTitle() { return title; }
        public String getIcon() { return icon; }
    }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false) private Long taskId;
    @Column(nullable = false, length = 140) private String taskName;
    @Column(nullable = false) private Long categoryId;
    @Column(nullable = false, length = 60) private String categoryName;
    @Column(nullable = false, length = 7) private String categoryColor;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Action action;
    @Enumerated(EnumType.STRING) @Column(length = 30) private TaskStatus status;
    @Enumerated(EnumType.STRING) @Column(length = 30) private TaskStatus previousStatus;
    @Column(nullable = false) private LocalDateTime occurredAt;
    @Column(length = 2000) private String note;
    private Long progressUpdateId;
    @Transient private String sessionDuration;
    @Transient private LocalDateTime sessionStartedAt;
    @Transient private List<TaskTimeLog> sessions;
    @Transient private int iterationNumber = 1;
    @Transient private boolean reopenedIteration;

    protected TaskActivity() {}

    public TaskActivity(Long taskId, String taskName, Long categoryId, String categoryName, String categoryColor,
                        Action action, TaskStatus status, TaskStatus previousStatus, LocalDateTime occurredAt, String note) {
        this.taskId = taskId;
        this.taskName = taskName;
        this.categoryId = categoryId;
        this.categoryName = categoryName;
        this.categoryColor = categoryColor;
        this.action = action;
        this.status = status;
        this.previousStatus = previousStatus;
        this.occurredAt = occurredAt;
        this.note = note;
    }

    @Column(name = "board_effective_at") private LocalDateTime boardEffectiveAt;
    @Column(name = "board_planned_date") private LocalDate boardPlannedDate;
    @Column(name = "board_deadline") private LocalDate boardDeadline;
    @Column(name = "board_priority") private String boardPriority;

    public LocalDateTime getBoardEffectiveAt() { return boardEffectiveAt; }
    public LocalDate getBoardPlannedDate() { return boardPlannedDate; }
    public LocalDate getBoardDeadline() { return boardDeadline; }
    public String getBoardPriority() { return boardPriority; }

    public void setBoardDetails(LocalDateTime effectiveAt, LocalDate plannedDate, LocalDate deadline, String priority) {
        boardEffectiveAt = effectiveAt;
        boardPlannedDate = plannedDate;
        boardDeadline = deadline;
        boardPriority = priority;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }
    public String getTaskName() { return taskName; }
    public Long getCategoryId() { return categoryId; }
    public String getCategoryName() { return categoryName; }
    public String getCategoryColor() { return categoryColor; }
    public Action getAction() { return action; }
    public TaskStatus getStatus() { return status; }
    public TaskStatus getPreviousStatus() { return previousStatus; }
    public void setPreviousStatus(TaskStatus previousStatus) { this.previousStatus = previousStatus; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(LocalDateTime occurredAt) { this.occurredAt = occurredAt; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public Long getProgressUpdateId() { return progressUpdateId; }
    public void setProgressUpdateId(Long progressUpdateId) { this.progressUpdateId = progressUpdateId; }
    public String getSessionDuration() { return sessionDuration; }
    public void setSessionDuration(String sessionDuration) { this.sessionDuration = sessionDuration; }
    public LocalDateTime getSessionStartedAt() { return sessionStartedAt; }
    public void setSessionStartedAt(LocalDateTime sessionStartedAt) { this.sessionStartedAt = sessionStartedAt; }
    public List<TaskTimeLog> getSessions() { return sessions != null ? sessions : List.of(); }
    public void setSessions(List<TaskTimeLog> sessions) { this.sessions = sessions; }
    public int getIterationNumber() { return iterationNumber; }
    public void setIterationNumber(int iterationNumber) { this.iterationNumber = Math.max(1, iterationNumber); }
    public boolean isReopenedIteration() { return reopenedIteration; }
    public void setReopenedIteration(boolean reopenedIteration) { this.reopenedIteration = reopenedIteration; }

    public boolean isTimelineDeletable(Task task) {
        return action == Action.UPDATED || action == Action.SESSION
                || (action == Action.STATUS_CHANGED && previousStatus != TaskStatus.COMPLETED && status != TaskStatus.COMPLETED)
                || (action == Action.COMPLETED && task.getStatus() == TaskStatus.COMPLETED
                    && occurredAt.equals(task.getCompletedAt()));
    }

    public boolean matchesStatusTransition(TaskActivity other) {
        return action == other.action && status == other.status
                && (previousStatus == other.previousStatus || previousStatus == null || other.previousStatus == null)
                && occurredAt != null && other.occurredAt != null
                && Math.abs(Duration.between(occurredAt, other.occurredAt).toSeconds()) <= 3;
    }

    public String getLabel() {
        if (action == Action.STATUS_CHANGED && status != null) {
            return status.getLabel();
        }
        if (action == Action.SESSION && sessionDuration != null) {
            return sessionDuration;
        }
        return action.getLabel();
    }

    public String getSummary() {
        if (action == Action.STATUS_CHANGED && status != null) {
            return "Moved to " + status.getLabel();
        }
        if (action == Action.SESSION) {
            return sessionDuration != null ? "Work session (" + sessionDuration + ")" : "Work session";
        }
        return action.getTitle();
    }

    /**
     * Removes duplicate activity rows (for example, trigger-recorded and app-recorded rows for the same transition)
     * while preserving distinct rapid round-trip state changes.
     */
    public static List<TaskActivity> deduplicate(List<TaskActivity> items) {
        if (items == null || items.isEmpty()) return List.of();
        Map<Long, List<LocalDateTime>> specificActivityTimes = new HashMap<>();
        for (TaskActivity item : items) {
            if (item.getAction() != Action.UPDATED) {
                List<LocalDateTime> times = specificActivityTimes.computeIfAbsent(item.getTaskId(), k -> new ArrayList<>());
                if (item.getOccurredAt() != null) times.add(item.getOccurredAt());
                if (item.getSessionStartedAt() != null) times.add(item.getSessionStartedAt());
            }
        }
        List<TaskActivity> result = new ArrayList<>();
        Map<Long, Integer> lastStateEventIndex = new HashMap<>();
        for (TaskActivity current : items) {
            if (current.isRedundantUpdate(specificActivityTimes.getOrDefault(current.getTaskId(), List.of()))) {
                continue;
            }
            if (current.getAction() == Action.STATUS_CHANGED || current.getAction() == Action.COMPLETED) {
                Integer prevIdx = lastStateEventIndex.get(current.getTaskId());
                if (prevIdx != null) {
                    TaskActivity prev = result.get(prevIdx);
                    if (prev.matchesStatusTransition(current)) {
                        if (shouldPreferCurrent(prev, current)) {
                            result.set(prevIdx, current);
                        }
                        continue;
                    }
                }
                lastStateEventIndex.put(current.getTaskId(), result.size());
                result.add(current);
                continue;
            }
            boolean duplicate = result.stream().anyMatch(prev ->
                    Objects.equals(prev.getTaskId(), current.getTaskId()) &&
                    prev.getAction() == current.getAction() &&
                    current.getAction() != Action.SESSION &&
                    (prev.getStatus() == current.getStatus() || current.getAction() == Action.CREATED) &&
                    prev.getOccurredAt() != null && current.getOccurredAt() != null &&
                    Math.abs(Duration.between(prev.getOccurredAt(), current.getOccurredAt()).toSeconds()) <= 3);
            if (!duplicate) {
                if (current.getAction() == Action.CREATED) {
                    lastStateEventIndex.put(current.getTaskId(), result.size());
                }
                result.add(current);
            }
        }
        return result;
    }

    public boolean isRedundantUpdate(List<LocalDateTime> specificActivityTimes) {
        return action == Action.UPDATED && occurredAt != null && progressUpdateId == null
                && (note == null || note.isBlank())
                && specificActivityTimes.stream().anyMatch(time -> time != null
                        && Duration.between(time, occurredAt).abs().compareTo(Duration.ofSeconds(3)) <= 0);
    }

    private static boolean shouldPreferCurrent(TaskActivity prev, TaskActivity current) {
        if (prev.getProgressUpdateId() == null && current.getProgressUpdateId() != null) {
            return true;
        }
        if (prev.getProgressUpdateId() != null && current.getProgressUpdateId() == null) {
            return false;
        }
        boolean prevHasNote = prev.getNote() != null && !prev.getNote().isBlank();
        boolean currentHasNote = current.getNote() != null && !current.getNote().isBlank();
        return !prevHasNote && currentHasNote;
    }
}
