package com.productivity.task.entity;

import com.productivity.core.entity.AuditableEntity;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "task_iterations", indexes = {
        @Index(name = "idx_task_iterations_task_id", columnList = "task_id")
})
public class TaskIteration extends AuditableEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "task_id", nullable = false)
    private Task task;

    @Column(nullable = false)
    private int iterationNumber = 1;

    @Column(name = "original_iteration_number")
    private Integer originalIterationNumber;

    public Integer getOriginalIterationNumber() { return originalIterationNumber; }
    public void setOriginalIterationNumber(Integer number) { originalIterationNumber = number; }

    @Column(nullable = false)
    private LocalDateTime startedAt = LocalDateTime.now();

    private LocalDateTime completedAt;

    @Column(length = 2000)
    private String completionNote;

    @Column(length = Task.MAX_DESCRIPTION_LENGTH)
    private String taskNotes;

    private LocalDate plannedDate;

    private LocalDate deadline;

    public String getTaskNotes() { return taskNotes; }
    public void setTaskNotes(String taskNotes) { this.taskNotes = taskNotes; }
    public LocalDate getPlannedDate() { return plannedDate; }
    public void setPlannedDate(LocalDate plannedDate) { this.plannedDate = plannedDate; }
    public LocalDate getDeadline() { return deadline; }
    public void setDeadline(LocalDate deadline) { this.deadline = deadline; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Task getTask() { return task; }
    public void setTask(Task task) { this.task = task; }
    public int getIterationNumber() { return iterationNumber; }
    public void setIterationNumber(int iterationNumber) { this.iterationNumber = Math.max(1, iterationNumber); }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
    public String getCompletionNote() { return completionNote; }
    public void setCompletionNote(String completionNote) { this.completionNote = completionNote; }
}
