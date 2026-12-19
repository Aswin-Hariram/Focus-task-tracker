package com.productivity.progress.service;

import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.task.entity.Task;
import com.productivity.task.service.TaskService;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ProgressService {
    private final ProgressUpdateRepository repository;
    private final TaskService tasks;

    public ProgressService(ProgressUpdateRepository repository, TaskService tasks) {
        this.repository = repository;
        this.tasks = tasks;
    }

    public Optional<LocalDateTime> latestRecordedAt(Long taskId) {
        return repository.findFirstByTaskIdOrderByRecordedAtDesc(taskId).map(ProgressUpdate::getRecordedAt);
    }

    public List<ProgressUpdate> forTask(Long taskId) { return repository.findByTaskIdOrderByRecordedAtDesc(taskId); }
    public List<ProgressUpdate> forTaskAndIteration(Long taskId, int iteration) {
        return repository.findByTaskIdAndIterationOrderByRecordedAtDesc(taskId, iteration);
    }
    public ProgressUpdate get(Long id) {
        return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Progress update not found"));
    }
    public ProgressUpdate requireBelongsToTask(Long id, Long taskId) {
        ProgressUpdate update = get(id);
        if (!update.getTask().getId().equals(taskId)) {
            throw new IllegalArgumentException("Progress update does not belong to this task");
        }
        return update;
    }

    @Transactional
    public ProgressUpdate add(Long taskId, ProgressUpdate update) {
        applyDetails(update, update.getDescription(), update.getReminder(), false);
        Task task = tasks.get(taskId);
        update.setTask(task);
        if (update.getRecordedAt() == null) {
            update.setRecordedAt(LocalDateTime.now());
        }
        update.setIteration(resolveIteration(taskId, task, update.getRecordedAt()));
        return repository.save(update);
    }

    @Transactional
    public void edit(Long taskId, Long updateId, String description, String reminder) {
        edit(taskId, updateId, description, reminder, null);
    }

    @Transactional
    public void edit(Long taskId, Long updateId, String description, String reminder, LocalDateTime recordedAt) {
        edit(taskId, updateId, description, reminder, recordedAt, false);
    }

    @Transactional
    public void edit(Long taskId, Long updateId, String description, String reminder,
                     LocalDateTime recordedAt, boolean milestone) {
        ProgressUpdate update = requireBelongsToTask(updateId, taskId);
        applyDetails(update, description, reminder, milestone);
        if (recordedAt != null) {
            update.setRecordedAt(recordedAt);
            update.setIteration(resolveIteration(taskId, update.getTask(), recordedAt));
        }
        repository.save(update);
    }

    @Transactional
    public ProgressUpdate addForActivity(Long taskId, LocalDateTime occurredAt, String description, String reminder) {
        ProgressUpdate update = new ProgressUpdate();
        applyDetails(update, description, reminder, true);
        update.setRecordedAt(occurredAt != null ? occurredAt : LocalDateTime.now());
        Task task = tasks.get(taskId);
        update.setTask(task);
        update.setIteration(resolveIteration(taskId, task, update.getRecordedAt()));
        return repository.save(update);
    }

    private int resolveIteration(Long taskId, Task task, LocalDateTime at) {
        var iterations = tasks.iterationsForTask(taskId);
        if (iterations.isEmpty()) {
            return task.getIteration();
        }
        return iterations.stream()
                .filter(item -> item.getStartedAt() != null && !item.getStartedAt().isAfter(at))
                .mapToInt(item -> item.getIterationNumber())
                .max()
                .orElse(1);
    }

    private void applyDetails(ProgressUpdate update, String description, String reminder, boolean milestone) {
        String notes = description == null ? "" : description.strip();
        if (!milestone && notes.isEmpty()) {
            throw new IllegalArgumentException("Describe the progress made");
        }
        if (notes.length() > 3000 || (reminder != null && reminder.length() > 1500)) {
            throw new IllegalArgumentException("Use up to 3,000 characters for progress and 1,500 for the reminder");
        }
        update.setDescription(notes);
        update.setReminder(reminder == null || reminder.isBlank() ? null : reminder.strip());
    }

    @Transactional
    public void saveReminder(Long taskId, Long progressId, int viewedIteration, String reminder) {
        String text = reminder.strip();
        if (text.length() > 1500) {
            throw new IllegalArgumentException("Things to remember must be 1,500 characters or fewer.");
        }
        if (progressId != null) {
            ProgressUpdate update = requireBelongsToTask(progressId, taskId);
            update.setReminder(text.isEmpty() ? null : text);
            return;
        }
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Enter something to remember.");
        }
        Task task = tasks.lockForTimelineEdit(taskId);
        if (task.getIteration() != viewedIteration) {
            throw new IllegalArgumentException("The current iteration changed. Open it before adding a reminder.");
        }
        ProgressUpdate update = new ProgressUpdate();
        update.setTask(task);
        update.setIteration(viewedIteration);
        update.setDescription("Thing to remember added");
        update.setReminder(text);
        repository.save(update);
    }

    @Transactional
    public void delete(Long id) {
        ProgressUpdate update = get(id);
        repository.delete(update);
    }

    @Transactional
    public void delete(Long taskId, Long updateId) {
        ProgressUpdate update = requireBelongsToTask(updateId, taskId);
        repository.delete(update);
    }
}
