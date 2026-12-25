package com.productivity.task.entity;

import com.productivity.core.entity.AuditableEntity;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Entity
@Table(name = "task_time_logs", indexes = {
        @Index(name = "idx_task_time_logs_task_id", columnList = "task_id")
})
public class TaskTimeLog extends AuditableEntity {
    public static final int MAX_NOTE_LENGTH = 1002;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id", nullable = false)
    private Task task;

    @Column(name = "iteration_number")
    private Integer iterationNumber;

    public Integer getIterationNumber() { return iterationNumber; }
    public void setIterationNumber(Integer iterationNumber) { this.iterationNumber = iterationNumber; }

    @Column(name = "progress_update_id")
    private Long progressUpdateId;

    public Long getProgressUpdateId() { return progressUpdateId; }
    public void setProgressUpdateId(Long id) { this.progressUpdateId = id; }

    @NotNull
    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @NotNull
    @Column(name = "ended_at", nullable = false)
    private LocalDateTime endedAt;

    @Column(name = "duration_seconds", nullable = false)
    private long durationSeconds;

    @Convert(converter = TimerInterval.Converter.class)
    @Column(name = "timer_intervals", columnDefinition = "text")
    private List<TimerInterval> timerIntervals;
    @Convert(converter = TimerDailySeconds.class)
    @Column(name = "daily_seconds", columnDefinition = "text")
    private Map<LocalDate, Long> dailySeconds;

    @Size(max = MAX_NOTE_LENGTH)
    @Column(length = MAX_NOTE_LENGTH)
    private String note;

    protected TaskTimeLog() {}

    public TaskTimeLog(Task task, LocalDateTime startedAt, LocalDateTime endedAt, long durationSeconds, String note) {
        this.task = task;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        this.durationSeconds = Math.max(0, durationSeconds);
        this.note = note == null ? null : note.trim();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Task getTask() { return task; }
    public void setTask(Task task) { this.task = task; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(LocalDateTime endedAt) { this.endedAt = endedAt; }
    public long getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(long durationSeconds) { this.durationSeconds = Math.max(0, durationSeconds); }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note == null ? null : note.trim(); }

    public List<TimerInterval> getTimerIntervals() {
        return timerIntervals == null ? null : List.copyOf(timerIntervals);
    }

    public void setTimerIntervals(List<TimerInterval> intervals) {
        timerIntervals = intervals == null ? null : List.copyOf(intervals);
    }

    public Map<LocalDate, Long> getDailySeconds() {
        return dailySeconds == null ? null : Map.copyOf(dailySeconds);
    }

    public void setDailySeconds(Map<LocalDate, Long> totals) {
        dailySeconds = totals == null ? null : Map.copyOf(totals);
    }

    public long secondsOn(LocalDate day) {
        if (dailySeconds != null) return dailySeconds.getOrDefault(day, 0L);
        if (timerIntervals != null) {
            return timerIntervals.stream()
                    .mapToLong(interval -> TimerDailySeconds.onDay(interval.start(), interval.end(), day))
                    .sum();
        }
        return TimerDailySeconds.onDay(endedAt.minusSeconds(durationSeconds), endedAt, day);
    }

    public long secondsThrough(LocalDateTime cutoff) {
        if (!startedAt.isBefore(cutoff)) return 0;
        if (!endedAt.isAfter(cutoff)) return durationSeconds;
        if (cutoff.toLocalTime().equals(java.time.LocalTime.MAX)) {
            return startedAt.toLocalDate().datesUntil(cutoff.toLocalDate().plusDays(1)).mapToLong(this::secondsOn).sum();
        }
        if (timerIntervals == null || timerIntervals.isEmpty()) {
            return Math.max(0, java.time.Duration.between(endedAt.minusSeconds(durationSeconds), cutoff).getSeconds());
        }
        return timerIntervals.stream().filter(interval -> interval.start().isBefore(cutoff))
                .mapToLong(interval -> java.time.Duration.between(interval.start(),
                        interval.end().isAfter(cutoff) ? cutoff : interval.end()).getSeconds()).sum();
    }

    public TaskTimeLog snapshotThrough(LocalDateTime cutoff) {
        if (!endedAt.isAfter(cutoff)) return this;
        TaskTimeLog snapshot = new TaskTimeLog(task, startedAt, cutoff, secondsThrough(cutoff), note);
        snapshot.setId(id);
        snapshot.setIterationNumber(iterationNumber);
        return snapshot;
    }

    public String getFormattedDuration() {
        return Task.formatSeconds(durationSeconds);
    }
}
