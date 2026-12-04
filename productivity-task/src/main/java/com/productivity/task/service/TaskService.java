package com.productivity.task.service;

import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TimerDailySeconds;
import com.productivity.task.entity.TimerInterval;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskIterationRepository;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class TaskService {
    private final TaskRepository repository;
    private final TaskIterationRepository taskIterations;
    private final TaskTimeLogRepository timeLogs;
    private final TaskActivityRepository activityRepository;

    public TaskService(TaskRepository repository) {
        this(repository, null, null, null);
    }

    public TaskService(TaskRepository repository, TaskIterationRepository taskIterations) {
        this(repository, taskIterations, null, null);
    }

    public TaskService(TaskRepository repository, TaskIterationRepository taskIterations, TaskTimeLogRepository timeLogs) {
        this(repository, taskIterations, timeLogs, null);
    }

    @Autowired
    public TaskService(TaskRepository repository,
                       @Autowired(required = false) TaskIterationRepository taskIterations,
                       @Autowired(required = false) TaskTimeLogRepository timeLogs,
                       @Autowired(required = false) TaskActivityRepository activityRepository) {
        this.repository = repository;
        this.taskIterations = taskIterations;
        this.timeLogs = timeLogs;
        this.activityRepository = activityRepository;
    }
    public Task get(Long id) { return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Task not found")); }
    public List<Task> search(String query, Long categoryId) { return repository.search(normalizeQuery(query), categoryId, null, null); }
    public List<Task> search(String query, Long categoryId, TaskStatus status, Priority priority) {
        return repository.search(normalizeQuery(query), categoryId, status, priority);
    }
    public List<Task> forDate(LocalDate date) { return repository.findByPlannedDateAndArchivedFalseOrderByPriorityDescCreatedAtAsc(date); }
    public List<Task> forBoard(LocalDate date) {
        LocalDate today = LocalDate.now();
        List<Task> boardTasks = date != null && date.equals(today)
                ? repository.findForBoardWithRollover(today, TaskStatus.COMPLETED, TaskStatus.BLOCKED,
                        today.atStartOfDay(), today.plusDays(1).atStartOfDay())
                : forDate(date);
        return boardTasks.stream()
                .sorted(Comparator.comparing(Task::getBoardPosition, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    public enum CompletionTransition {
        REOPEN, REMOVE_COMPLETION
    }

    public static class BoardMoveRejectedException extends IllegalArgumentException {
        public BoardMoveRejectedException(String message) { super(message); }
    }

    @Transactional
    public void placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after) {
        placeOnBoard(id, date, status, before, after, null);
    }

    @Transactional
    public void placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after,
                             CompletionTransition completionTransition) {
        Task moved = getForUpdate(id);
        if (completionTransition != null &&
                (moved.getStatus() != TaskStatus.COMPLETED || status == TaskStatus.COMPLETED)) {
            throw new BoardMoveRejectedException("This task is no longer eligible for that completion change. Refresh the board and try again.");
        }
        List<Task> boardTasks = forBoard(date);
        if (boardTasks.stream().noneMatch(task -> task.getId().equals(id))) {
            throw new ResourceNotFoundException("Task is no longer on this board");
        }

        List<Task> destination = new ArrayList<>(boardTasks.stream()
                .filter(task -> task.getStatus().getBoardColumn() == status.getBoardColumn() && !task.getId().equals(id))
                .toList());
        int position = destination.size();
        Long anchor = before != null ? before : after;
        if (anchor != null) {
            position = 0;
            while (position < destination.size() && !destination.get(position).getId().equals(anchor)) {
                position++;
            }
            if (position == destination.size()) {
                throw new BoardMoveRejectedException("Drop position is no longer available");
            }
            if (before == null) position++;
        }

        if (completionTransition == CompletionTransition.REMOVE_COMPLETION) {
            rollBackStatus(moved, status);
        } else if (moved.getStatus() != status) {
            changeStatus(moved, status, null);
        }
        destination.add(position, moved);
        for (int i = 0; i < destination.size(); i++) {
            destination.get(i).setBoardPosition(i);
        }
    }

    public static final List<TaskStatus> NON_OVERDUE_STATUSES = List.of(TaskStatus.COMPLETED, TaskStatus.BLOCKED);

    public List<Task> overdue() {
        return repository.findByDeadlineBeforeAndStatusNotInAndArchivedFalseOrderByDeadlineAsc(
                LocalDate.now(), NON_OVERDUE_STATUSES);
    }
    public List<Task> starred() {
        return repository.findByStarredTrueAndArchivedFalseOrderByStarredAtDescCreatedAtDesc();
    }
    @Transactional
    public Task toggleStar(Long id) {
        Task task = get(id);
        boolean next = !task.isStarred();
        task.setStarred(next);
        task.setStarredAt(next ? LocalDateTime.now() : null);
        return repository.save(task);
    }
    @Transactional
    public Task setStarred(Long id, boolean starred) {
        Task task = get(id);
        task.setStarred(starred);
        task.setStarredAt(starred ? LocalDateTime.now() : null);
        return repository.save(task);
    }
    public List<Task> completed(String query, Long categoryId, LocalDate from, LocalDate to) {
        LocalDateTime start = from == null ? LocalDate.of(1970, 1, 1).atStartOfDay() : from.atStartOfDay();
        LocalDateTime before = to == null ? LocalDate.of(9999, 12, 31).atStartOfDay() : to.plusDays(1).atStartOfDay();
        return repository.searchCompleted(normalizeQuery(query), categoryId, start, before);
    }

    @Transactional
    public Task save(Task task) {
        boolean isNew = task.getId() == null;
        validateDates(task);
        synchronizeCompletion(task, task.getStatus());
        Task saved = repository.save(task);
        if (isNew) {
            recordActivity(saved, TaskActivity.Action.CREATED, saved.getStatus(), null,
                    saved.getCreatedAt() != null ? saved.getCreatedAt() : LocalDateTime.now(), null);
            if (saved.getStatus() == TaskStatus.COMPLETED) {
                recordActivity(saved, TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED, null,
                        saved.getCompletedAt() != null ? saved.getCompletedAt() : LocalDateTime.now(), saved.getCompletionNote());
            }
        }
        return saved;
    }

    @Transactional
    public Task save(Task task, TaskStatus status, String completionNote) {
        if (task.getId() == null) {
            task.setStatus(status != null ? status : TaskStatus.YET_TO_START);
            if (completionNote != null && !completionNote.isBlank()) {
                task.setCompletionNote(completionNote.trim());
            } else {
                task.setCompletionNote(null);
            }
            synchronizeCompletion(task, task.getStatus());
            return save(task);
        }
        validateDates(task);
        Task saved = getForUpdate(task.getId());
        saved.setName(task.getName());
        saved.setDescription(task.getDescription());
        saved.setPlannedDate(task.getPlannedDate());
        saved.setDeadline(task.getDeadline());
        saved.setPriority(task.getPriority());
        saved.setCategory(task.getCategory());

        if (saved.getStatus() == status) {
            saved.setCompletionNote(completionNote);
        } else {
            if (saved.getStatus() != TaskStatus.COMPLETED) {
                saved.setCompletionNote(completionNote);
            }
            changeStatus(saved, status, completionNote);
        }
        return saved;
    }

    private void validateDates(Task task) {
        if (task.getDeadline() != null && task.getDeadline().isBefore(task.getPlannedDate())) {
            throw new IllegalArgumentException("Deadline cannot be earlier than the planned date");
        }
    }

    @Transactional
    public void updateDescription(Long id, String description) {
        if (description.length() > Task.MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("Use 3,000 characters or fewer");
        }
        getForUpdate(id).setDescription(description);
    }

    @Transactional
    public void completeSelected(List<Long> ids) {
        if (ids.isEmpty() || ids.size() > 500 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("Select between 1 and 500 valid tasks.");
        }
        // Acquire locks in the same order for overlapping batches.
        for (Long id : ids.stream().distinct().sorted().toList()) {
            Task task = getForUpdate(id);
            if (task.getStatus() != TaskStatus.COMPLETED) changeStatus(task, TaskStatus.COMPLETED, null);
        }
    }

    @Transactional
    public Task duplicate(Long id) {
        Task source = get(id);
        Task copy = new Task();
        String name = source.getName();
        String suffix = " (copy)";
        int limit = 140 - suffix.length();
        int length = Math.min(name.length(), limit);
        if (length < name.length() && Character.isHighSurrogate(name.charAt(length - 1))) {
            length--;
        }
        copy.setName(name.substring(0, length).stripTrailing() + suffix);
        copy.setDescription(source.getDescription());
        copy.setCategory(source.getCategory());
        copy.setPriority(source.getPriority());
        copy.setPlannedDate(source.getPlannedDate());
        copy.setDeadline(source.getDeadline());
        return save(copy);
    }

    @Transactional
    public void changeStatus(Long id, TaskStatus status, String completionNote) {
        changeStatus(getForUpdate(id), status, completionNote);
    }

    private void changeStatus(Task task, TaskStatus status, String completionNote) {
        TaskStatus previous = task.getStatus();
        if (reopenCompletedTask(task, status)) {
            recordActivity(task, TaskActivity.Action.STATUS_CHANGED, status, previous, LocalDateTime.now(), completionNote);
            return;
        }
        task.setStatus(status);
        if (completionNote != null && !completionNote.isBlank()) task.setCompletionNote(completionNote.trim());
        synchronizeCompletion(task, status);
        if (status == TaskStatus.COMPLETED) {
            if (task.getTimerStatus() != TaskTimerStatus.STOPPED) {
                stopTimer(task, task.getTimerSessionNote() == null ? "Completed task" : null);
            }
            recordIterationCompletion(task, task.getIteration(), task.getCompletedAt(), task.getCompletionNote());
            recordActivity(task, TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED, previous,
                    task.getCompletedAt() != null ? task.getCompletedAt() : LocalDateTime.now(), task.getCompletionNote());
        } else if (previous != status) {
            recordActivity(task, TaskActivity.Action.STATUS_CHANGED, status, previous,
                    LocalDateTime.now(), task.getCompletionNote());
        }
    }

    @Transactional
    public Task lockForTimelineEdit(Long id) {
        return getForUpdate(id);
    }

    private Task getForUpdate(Long id) {
        return repository.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Task not found"));
    }

    @Transactional
    public void reopenFromTimeline(Task task, LocalDateTime startedAt) {
        TaskStatus previous = task.getStatus();
        beginNewIteration(task, TaskStatus.IN_PROGRESS, startedAt);
        repository.flush();
        recordActivity(task, TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, previous,
                startedAt != null ? startedAt : LocalDateTime.now(), "Reopened from timeline");
    }

    @Transactional
    public void correctMilestoneDate(TaskActivity event, LocalDateTime correctedAt) {
        LocalDateTime previousAt = event.getOccurredAt();
        if (correctedAt.equals(previousAt)) return;

        Long taskId = event.getTaskId();
        if (event.getAction() == TaskActivity.Action.CREATED) {
            repository.correctCreatedAt(taskId, previousAt, correctedAt);
            if (taskIterations != null) {
                taskIterations.findByTaskIdAndIterationNumber(taskId, 1)
                        .filter(iteration -> previousAt.equals(iteration.getStartedAt()))
                        .ifPresent(iteration -> iteration.setStartedAt(correctedAt));
            }
        } else if (event.getAction() == TaskActivity.Action.COMPLETED) {
            Task task = get(taskId);
            if (previousAt.equals(task.getCompletedAt())) task.setCompletedAt(correctedAt);
            for (TaskIteration iteration : iterationsForTask(taskId)) {
                if (previousAt.equals(iteration.getCompletedAt())) iteration.setCompletedAt(correctedAt);
            }
        }

        event.setOccurredAt(correctedAt);
    }

    public List<TaskIteration> iterationsForTask(Long taskId) {
        return taskIterations != null ? taskIterations.findByTaskIdOrderByIterationNumberAsc(taskId) : List.of();
    }

    @Transactional
    public Task startRework(Long id, LocalDate newPlannedDate, LocalDate newDeadline) {
        Task task = get(id);
        TaskStatus previous = task.getStatus();
        if (newPlannedDate != null) {
            task.setPlannedDate(newPlannedDate);
        }
        if (newDeadline != null) {
            if (task.getPlannedDate() != null && newDeadline.isBefore(task.getPlannedDate())) {
                throw new IllegalArgumentException("Deadline cannot be earlier than planned date");
            }
            task.setDeadline(newDeadline);
        } else {
            task.setDeadline(null);
        }
        beginNewIteration(task, TaskStatus.IN_PROGRESS);
        Task saved = repository.save(task);
        recordActivity(saved, TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, previous,
                LocalDateTime.now(), "Started rework");
        return saved;
    }

    private void rollBackStatus(Task task, TaskStatus status) {
        List<TaskActivity> removed = new ArrayList<>();
        LocalDateTime cutoff = null;
        for (TaskActivity event : activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId())) {
            var action = event.getAction();
            if ((action == TaskActivity.Action.CREATED || action == TaskActivity.Action.STATUS_CHANGED)
                    && event.getStatus() == status) {
                cutoff = event.getOccurredAt();
                break;
            }
            if (action == TaskActivity.Action.STATUS_CHANGED || action == TaskActivity.Action.COMPLETED) {
                removed.add(event);
                // Older task records may only capture the target as the state before a transition.
                if (event.getPreviousStatus() == status) {
                    cutoff = event.getOccurredAt();
                    break;
                }
            }
        }
        if (cutoff == null) {
            throw new BoardMoveRejectedException("This task has no recorded history for " + status.getLabel() + ".");
        }

        activityRepository.deleteAll(removed);
        for (TaskIteration iteration : iterationsForTask(task.getId())) {
            if (iteration.getIterationNumber() == task.getIteration()
                    || (iteration.getCompletedAt() != null && !iteration.getCompletedAt().isBefore(cutoff))) {
                iteration.setCompletedAt(null);
                iteration.setCompletionNote(null);
            }
        }
        task.setStatus(status);
        task.setCompletedAt(null);
        task.setCompletionNote(null);
    }

    private boolean reopenCompletedTask(Task task, TaskStatus status) {
        if (task.getStatus() != TaskStatus.COMPLETED || status == TaskStatus.COMPLETED) {
            return false;
        }
        beginNewIteration(task, status);
        return true;
    }

    private void beginNewIteration(Task task, TaskStatus status) {
        beginNewIteration(task, status, LocalDateTime.now());
    }

    private void beginNewIteration(Task task, TaskStatus status, LocalDateTime startedAt) {
        int previousIteration = task.getIteration();
        recordIterationCompletion(task, previousIteration, task.getCompletedAt(), task.getCompletionNote());

        task.setIteration(previousIteration + 1);
        task.setStatus(status);
        task.setCompletedAt(null);
        task.setCompletionNote(null);

        if (taskIterations != null) {
            TaskIteration iteration = new TaskIteration();
            iteration.setTask(task);
            iteration.setIterationNumber(task.getIteration());
            iteration.setStartedAt(startedAt);
            taskIterations.save(iteration);
        }
    }

    private void recordIterationCompletion(Task task, int iteration, LocalDateTime completedAt, String note) {
        if (taskIterations == null) return;
        TaskIteration record = taskIterations.findByTaskIdAndIterationNumber(task.getId(), iteration)
                .orElseGet(() -> {
                    TaskIteration iter = new TaskIteration();
                    iter.setTask(task);
                    iter.setIterationNumber(iteration);
                    iter.setStartedAt(task.getCreatedAt() != null ? task.getCreatedAt() : LocalDateTime.now());
                    return iter;
                });
        record.setCompletedAt(completedAt != null ? completedAt : LocalDateTime.now());
        if (note != null && !note.isBlank()) record.setCompletionNote(note);
        taskIterations.save(record);
    }

    @Transactional
    public void archive(Long id) { get(id).setArchived(true); }

    @Transactional
    public void delete(Long id) {
        Task task = get(id);
        recordActivity(task, TaskActivity.Action.DELETED, task.getStatus(), null, LocalDateTime.now(), null);
        if (taskIterations != null) {
            taskIterations.deleteByTaskId(id);
        }
        if (timeLogs != null) {
            timeLogs.deleteByTaskId(id);
        }
        repository.delete(task);
    }

    @Transactional
    public Task startTimer(Long taskId) {
        return startTimer(taskId, null);
    }

    @Transactional
    public Task startTimer(Long taskId, String note) {
        Task task = getForUpdate(taskId);
        if (task.getStatus() != TaskStatus.IN_PROGRESS) {
            throw new IllegalArgumentException("Move this task to In progress before starting its timer.");
        }
        if (task.getTimerStatus() == TaskTimerStatus.RUNNING) {
            return task;
        }

        LocalDateTime now = LocalDateTime.now();
        if (task.getTimerStatus() == TaskTimerStatus.STOPPED) {
            task.setTimerAccumulatedSeconds(0L);
            task.setTimerDailySeconds(java.util.Map.of());
            task.setTimerIntervals(List.of());
            task.setTimerSessionStartedAt(now);
            task.setTimerSessionNote(normalizeSessionNote(note));
        } else {
            if (task.getTimerSessionStartedAt() == null) {
                LocalDateTime lastUpdated = task.getUpdatedAt() == null ? now : task.getUpdatedAt();
                task.setTimerSessionStartedAt(lastUpdated.minusSeconds(task.getTimerAccumulatedSeconds()));
            }
        }
        var daily = task.getTimerDailySeconds();
        daily.putIfAbsent(now.toLocalDate(), 0L);
        task.setTimerDailySeconds(daily);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(now);
        return repository.save(task);
    }

    @Transactional
    public Task pauseTimer(Long taskId) {
        Task task = getForUpdate(taskId);
        if (task.getTimerStatus() != TaskTimerStatus.RUNNING) {
            return task;
        }
        pauseTaskTimer(task, LocalDateTime.now());
        return repository.save(task);
    }

    private void pauseTaskTimer(Task task, LocalDateTime now) {
        if (task.getTimerStatus() == TaskTimerStatus.RUNNING && task.getTimerStartedAt() != null) {
            if (task.getTimerSessionStartedAt() == null) {
                task.setTimerSessionStartedAt(task.getTimerStartedAt().minusSeconds(task.getTimerAccumulatedSeconds()));
            }
            var daily = task.getTimerDailySeconds();
            var intervals = task.recordedTimerIntervals();
            intervals.add(new TimerInterval(task.getTimerStartedAt(), now));
            task.setTimerIntervals(intervals);
            TimerDailySeconds.addInterval(daily, task.getTimerStartedAt(), now);
            task.setTimerDailySeconds(daily);
            task.setTimerAccumulatedSeconds(task.getActiveSessionSeconds(now));
        }
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerStartedAt(null);
    }

    @Transactional
    public Task stopTimer(Long taskId, String note) {
        return stopTimer(getForUpdate(taskId), note);
    }

    private Task stopTimer(Task task, String note) {
        if (task.getTimerStatus() == TaskTimerStatus.STOPPED) {
            return task;
        }
        note = normalizeSessionNote(note);
        if (note == null) note = task.getTimerSessionNote();
        LocalDateTime now = LocalDateTime.now();
        long sessionSeconds = task.getActiveSessionSeconds(now);
        var daily = task.getTimerDailySeconds();
        var intervals = task.recordedTimerIntervals();
        if (task.getTimerStatus() == TaskTimerStatus.RUNNING) {
            TimerDailySeconds.addInterval(daily, task.getTimerStartedAt(), now);
            if (task.getTimerStartedAt() != null) intervals.add(new TimerInterval(task.getTimerStartedAt(), now));
        }
        if (sessionSeconds == 0) {
            LocalDateTime startedAt = task.getTimerSessionStartedAt();
            daily.merge((startedAt == null ? now : startedAt).toLocalDate(), 1L, Long::sum);
        }

        long recordedSeconds = Math.max(1, sessionSeconds);
        task.setTotalTimeSpentSeconds(task.getTotalTimeSpentSeconds() + recordedSeconds);
        if (timeLogs != null) {
            LocalDateTime startedAt = task.getTimerSessionStartedAt();
            if (startedAt == null) startedAt = now.minusSeconds(recordedSeconds);
            TaskTimeLog log = new TaskTimeLog(task, startedAt, now, recordedSeconds, note);
            log.setDailySeconds(daily);
            log.setTimerIntervals(intervals);
            timeLogs.save(log);
        }

        task.setTimerStatus(TaskTimerStatus.STOPPED);
        task.setTimerStartedAt(null);
        task.setTimerAccumulatedSeconds(0L);
        task.setTimerDailySeconds(null);
        task.setTimerIntervals(null);
        task.setTimerSessionStartedAt(null);
        task.setTimerSessionNote(null);
        return repository.save(task);
    }

    public List<TaskTimeLog> timeLogsForTask(Long taskId) {
        return timeLogs != null ? timeLogs.findByTaskIdOrderByStartedAtDesc(taskId) : List.of();
    }

    @Transactional
    public void updateSessionNote(Long taskId, Long sessionId, String note) {
        TaskTimeLog session = timeLogs.findByIdAndTaskId(sessionId, taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Work session not found"));
        session.setNote(normalizeSessionNote(note));
    }

    @Transactional
    public void updateSession(Long taskId, Long sessionId, LocalDateTime startedAt, LocalDateTime endedAt, String note) {
        if (startedAt == null || endedAt == null) {
            throw new IllegalArgumentException("Start and end time are required.");
        }
        if (endedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("End time must be on or after start time.");
        }
        Task task = getForUpdate(taskId);
        TaskTimeLog session = timeLogs.findByIdAndTaskId(sessionId, taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Work session not found"));
        session.setNote(normalizeSessionNote(note));
        // The editor displays timestamps to the second. A note-only edit must preserve recorded timer intervals.
        if (startedAt.equals(session.getStartedAt().truncatedTo(ChronoUnit.SECONDS))
                && endedAt.equals(session.getEndedAt().truncatedTo(ChronoUnit.SECONDS))) {
            return;
        }
        long oldDuration = session.getDurationSeconds();
        long newDuration = Math.max(1L, java.time.Duration.between(startedAt, endedAt).getSeconds());
        session.setStartedAt(startedAt);
        session.setEndedAt(endedAt);
        session.setDurationSeconds(newDuration);
        java.util.Map<LocalDate, Long> daily = new java.util.LinkedHashMap<>();
        TimerDailySeconds.addInterval(daily, startedAt, endedAt);
        session.setDailySeconds(daily);
        session.setTimerIntervals(List.of(new TimerInterval(startedAt, endedAt)));
        task.setTotalTimeSpentSeconds(Math.max(0L, task.getTotalTimeSpentSeconds() - oldDuration + newDuration));
        timeLogs.save(session);
        repository.save(task);
    }

    @Transactional
    public void updateIterationCompletionNote(Long taskId, int iterationNumber, String completionNote) {
        if (taskIterations == null) {
            throw new ResourceNotFoundException("Iteration not found");
        }
        Task task = get(taskId);
        if (iterationNumber < 1 || iterationNumber > task.getIteration()) {
            throw new ResourceNotFoundException("Iteration not found");
        }
        TaskIteration iteration = taskIterations.findByTaskIdAndIterationNumber(taskId, iterationNumber)
                .orElseGet(() -> {
                    TaskIteration iter = new TaskIteration();
                    iter.setTask(task);
                    iter.setIterationNumber(iterationNumber);
                    iter.setStartedAt(task.getCreatedAt() != null ? task.getCreatedAt() : LocalDateTime.now());
                    return iter;
                });
        String normalized = completionNote == null || completionNote.isBlank() ? null : completionNote.trim();
        if (normalized != null && normalized.length() > 2000) {
            throw new IllegalArgumentException("Completion note must be 2,000 characters or fewer.");
        }
        iteration.setCompletionNote(normalized);
        taskIterations.save(iteration);
    }

    private String normalizeSessionNote(String note) {
        if (note == null || note.isBlank()) return null;
        String trimmed = note.trim();
        if (trimmed.length() > 500) {
            throw new IllegalArgumentException("Work session notes must be 500 characters or fewer.");
        }
        return trimmed;
    }

    public long timerDayBaseSeconds(Task task, LocalDate day) {
        return task.getTimerDailySeconds().getOrDefault(day, 0L) + timeLogsForTask(task.getId()).stream()
                .mapToLong(log -> log.secondsOn(day)).sum();
    }

    public List<Task> getActiveTimers() {
        return repository.findByTimerStatus(TaskTimerStatus.RUNNING);
    }

    public List<Task> findOpenTimerTasks(String query, Long categoryId) {
        return repository.findOpenTimerTasks(normalizeQuery(query), categoryId, TaskTimerStatus.STOPPED);
    }

    public Optional<Task> getActiveTimer() {
        return repository.findFirstByTimerStatus(TaskTimerStatus.RUNNING);
    }

    private void recordActivity(Task task, TaskActivity.Action action, TaskStatus status,
                                TaskStatus previousStatus, LocalDateTime occurredAt, String note) {
        if (activityRepository == null || task == null || task.getId() == null) return;
        List<TaskActivity> existing = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId());
        LocalDateTime eventTime = occurredAt != null ? occurredAt : LocalDateTime.now();
        boolean alreadyRecorded = existing.stream().anyMatch(a ->
                a.getAction() == action &&
                (action == TaskActivity.Action.CREATED || a.getStatus() == status) &&
                a.getOccurredAt() != null &&
                ((action == TaskActivity.Action.COMPLETED || action == TaskActivity.Action.STATUS_CHANGED)
                        ? eventTime.equals(a.getOccurredAt())
                        : Math.abs(Duration.between(a.getOccurredAt(), eventTime).toSeconds()) <= 3));
        if (alreadyRecorded) {
            return;
        }
        Long categoryId = task.getCategory() != null && task.getCategory().getId() != null ? task.getCategory().getId() : 0L;
        String categoryName = task.getCategory() != null && task.getCategory().getName() != null ? task.getCategory().getName() : "General";
        String categoryColor = task.getCategory() != null && task.getCategory().getColor() != null ? task.getCategory().getColor() : "#64748b";
        TaskActivity act = new TaskActivity(
                task.getId(),
                task.getName(),
                categoryId,
                categoryName,
                categoryColor,
                action,
                status,
                previousStatus,
                eventTime,
                note
        );
        activityRepository.save(act);
    }

    private void synchronizeCompletion(Task task, TaskStatus status) {
        if (status == TaskStatus.COMPLETED && task.getCompletedAt() == null) task.setCompletedAt(LocalDateTime.now());
        if (status != TaskStatus.COMPLETED) task.setCompletedAt(null);
    }

    private String normalizeQuery(String value) { return value == null ? "" : value.trim(); }
}
