package com.productivity.task.service;

import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.framework.port.TaskContextPort;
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
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.HashMap;
import java.util.stream.Collectors;
import org.springframework.beans.BeanUtils;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.hibernate.Session;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class TaskService implements TaskContextPort {
    private final TaskRepository repository;
    private final TaskIterationRepository taskIterations;
    private final TaskTimeLogRepository timeLogs;
    private final TaskActivityRepository activityRepository;
    @Autowired(required = false)
    private EntityManager entityManager;
    private volatile Boolean postgresDatabase;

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
    @Override
    public Optional<Integer> currentIteration(Long taskId) {
        if (taskId == null) return Optional.empty();
        return repository.findById(taskId).map(Task::getIteration);
    }

    public Optional<Task> findById(Long id) { return repository.findById(id); }
    public long archivedCount() { return repository.countByArchivedTrue(); }
    public List<Task> findByIds(Collection<Long> ids) { return repository.findAllById(ids); }
    public Task get(Long id) { return findById(id).orElseThrow(() -> new ResourceNotFoundException("Task not found")); }
    public List<Task> search(String query, Long categoryId) { return repository.search(normalizeQuery(query), categoryId, null, null); }
    public List<Task> search(String query, Long categoryId, TaskStatus status, Priority priority) {
        return repository.search(normalizeQuery(query), categoryId, status, priority);
    }
    public List<Task> forDate(LocalDate date) { return repository.findByPlannedDateAndArchivedFalseOrderByPriorityDescCreatedAtAsc(date); }
    public List<Task> forBoard(LocalDate date) {
        LocalDate today = LocalDate.now();
        if (date != null && date.isBefore(today)) return boardHistory(date, date).get(date);
        List<Task> boardTasks = date != null && date.equals(today)
                ? repository.findForBoardWithRollover(today, TaskStatus.COMPLETED, TaskStatus.BLOCKED,
                        today.atStartOfDay(), today.plusDays(1).atStartOfDay())
                : forDate(date);
        return boardTasks.stream()
                .sorted(Comparator.comparing(Task::getBoardPosition, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    public Map<LocalDate, List<Task>> boardHistory(LocalDate start, LocalDate end) {
        var days = new HashMap<LocalDate, List<Task>>();
        List<Task> primaryCandidates = repository.findByPlannedDateLessThanEqualAndArchivedFalseOrderByBoardPositionAscIdAsc(end);
        List<Task> candidates = new ArrayList<>(primaryCandidates);
        Set<Long> seenIds = primaryCandidates.stream().map(Task::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (taskIterations != null) {
            for (Task extra : repository.findHistoricalBoardCandidates(end, end.plusDays(1).atStartOfDay())) {
                if (extra != null && extra.getId() != null && seenIds.add(extra.getId())) {
                    candidates.add(extra);
                }
            }
        }
        Map<Long, List<TaskIteration>> iterationsByTask = Map.of();
        if (taskIterations != null && !seenIds.isEmpty()) {
            iterationsByTask = taskIterations.findByTaskIdInOrderByIterationNumberAsc(seenIds).stream()
                    .collect(Collectors.groupingBy(item -> item.getTask().getId()));
        }
        Map<Long, List<TaskTimeLog>> logsByTask = timeLogs == null || seenIds.isEmpty() ? Map.of()
                : timeLogs.findByTaskIdInOrderByStartedAtDesc(seenIds).stream()
                        .collect(Collectors.groupingBy(log -> log.getTask().getId()));
        Map<Long, List<TaskActivity>> events = activityRepository == null ? Map.of() : activityRepository.findByActionInAndOccurredAtGreaterThanEqualOrderByOccurredAtAscIdAsc(
                List.of(TaskActivity.Action.STATUS_CHANGED, TaskActivity.Action.COMPLETED), start.atStartOfDay())
                .stream().collect(Collectors.groupingBy(TaskActivity::getTaskId));
        LocalDate today = LocalDate.now();
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            if (!date.isBefore(today)) {
                days.put(date, forBoard(date));
                continue;
            }
            List<Task> day = new ArrayList<>();
            for (Task task : candidates) {
                List<TaskIteration> taskIters = iterationsByTask.getOrDefault(task.getId(), List.of());
                TaskIteration historicalIter = resolveHistoricalBoardIteration(task, taskIters, date);
                LocalDate effectivePlannedDate = historicalIter != null
                        ? (historicalIter.getPlannedDate() != null ? historicalIter.getPlannedDate() : historicalIter.getStartedAt().toLocalDate())
                        : task.getPlannedDate();
                if (effectivePlannedDate == null || effectivePlannedDate.isAfter(date)) continue;

                LocalDateTime effectiveCompletedAt = historicalIter != null ? historicalIter.getCompletedAt() : task.getCompletedAt();
                TaskStatus status = historicalIter != null
                        ? (effectiveCompletedAt != null ? TaskStatus.COMPLETED : task.getStatus())
                        : task.getStatus();
                boolean closedOnDate = effectiveCompletedAt != null && effectiveCompletedAt.toLocalDate().equals(date);
                List<TaskActivity> taskEvents = events.getOrDefault(task.getId(), List.of());
                for (TaskActivity event : taskEvents) {
                    LocalDate eventDate = event.getOccurredAt().toLocalDate();
                    if (eventDate.isAfter(date)) {
                        if (event.getPreviousStatus() != null) status = event.getPreviousStatus();
                        break;
                    }
                    if (event.getStatus() != null) status = event.getStatus();
                    if (eventDate.equals(date)) closedOnDate = true;
                }
                if (status == TaskStatus.COMPLETED && effectiveCompletedAt != null
                        && effectiveCompletedAt.toLocalDate().isAfter(date)
                        && taskEvents.isEmpty()) status = TaskStatus.YET_TO_START;
                if (effectivePlannedDate.equals(date) || closedOnDate
                        || status == TaskStatus.YET_TO_START || status == TaskStatus.IN_PROGRESS) {
                    Task snapshot = new Task();
                    BeanUtils.copyProperties(task, snapshot);
                    snapshot.setStatus(status);
                    if (historicalIter != null) {
                        snapshot.setIteration(historicalIter.getIterationNumber());
                        snapshot.setPlannedDate(effectivePlannedDate);
                        snapshot.setDeadline(historicalIter.getDeadline());
                        snapshot.setDescription(historicalIter.getTaskNotes());
                        snapshot.setCompletedAt(effectiveCompletedAt);
                        snapshot.setCompletionNote(historicalIter.getCompletionNote());
                    }
                    snapshot.setTimerStatus(TaskTimerStatus.STOPPED);
                    snapshot.setTimerStartedAt(null);
                    snapshot.setTimerAccumulatedSeconds(0L);
                    snapshot.setTotalTimeSpentSeconds(historicalBoardSeconds(snapshot.getIteration(), task.getIteration(), date, taskIters,
                            logsByTask.getOrDefault(task.getId(), List.of())));
                    day.add(snapshot);
                }
            }
            days.put(date, day);
        }
        return days;
    }

    private long historicalBoardSeconds(int iteration, int currentIteration, LocalDate date, List<TaskIteration> iterations,
                                        List<TaskTimeLog> logs) {
        Map<Integer, LocalDateTime> starts = new HashMap<>();
        for (TaskIteration item : iterations) {
            if (item.getStartedAt() != null) {
                starts.put(item.getIterationNumber(), item.getStartedAt());
            }
            if (item.getCompletedAt() != null && item.getIterationNumber() < currentIteration) {
                starts.putIfAbsent(item.getIterationNumber() + 1, item.getCompletedAt().plusNanos(1));
            }
        }
        LocalDateTime cutoff = date.plusDays(1).atStartOfDay();
        return logs.stream()
                .filter(log -> log.getStartedAt().isBefore(cutoff))
                .filter(log -> resolveIterationForTimestamp(log.getStartedAt(), starts) == iteration)
                .mapToLong(log -> {
                    if (!log.getEndedAt().isAfter(cutoff)) return log.getDurationSeconds();
                    LocalDate start = log.getStartedAt().toLocalDate();
                    return start.datesUntil(date.plusDays(1)).mapToLong(log::secondsOn).sum();
                }).sum();
    }

    private TaskIteration resolveHistoricalBoardIteration(Task task, List<TaskIteration> taskIters, LocalDate date) {
        if (taskIters == null || taskIters.isEmpty() || task.getIteration() <= 1) {
            return null;
        }
        TaskIteration matched = null;
        for (TaskIteration iter : taskIters) {
            LocalDate startDay = iter.getPlannedDate() != null
                    ? iter.getPlannedDate()
                    : (iter.getStartedAt() != null ? iter.getStartedAt().toLocalDate() : null);
            if (startDay != null && !startDay.isAfter(date)) {
                matched = iter;
            }
        }
        return matched != null && matched.getIterationNumber() < task.getIteration() ? matched : null;
    }

    public enum CompletionTransition {
        REOPEN, REMOVE_COMPLETION
    }

    public static class BoardMoveRejectedException extends IllegalArgumentException {
        public BoardMoveRejectedException(String message) { super(message); }
    }

    @Transactional
    public void placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after) {
        placeOnBoard(id, date, status, before, after, null, null);
    }

    @Transactional
    public void placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after,
                             CompletionTransition completionTransition) {
        placeOnBoard(id, date, status, before, after, completionTransition, null);
    }

    @Transactional
    public TaskActivity placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after,
                                     CompletionTransition completionTransition, String completionNote) {
        return placeOnBoard(id, date, status, before, after, completionTransition, completionNote, null);
    }

    /**
     * Places a task at a specific board column position and returns any activity recorded for a status transition.
     */
    @Transactional
    public TaskActivity placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after,
                                     CompletionTransition completionTransition, String completionNote,
                                     LocalDateTime occurredAt) {
        boolean pastBoard = date.isBefore(LocalDate.now());
        if (pastBoard && (before != null || after != null)) {
            throw new BoardMoveRejectedException("Cards cannot be reordered on a past board.");
        }
        List<Task> initialBoardTasks = forBoard(date);
        Set<Long> lockIds = new TreeSet<>();
        if (id != null) lockIds.add(id);
        for (Task task : initialBoardTasks) {
            if (task.getId() != null) lockIds.add(task.getId());
        }
        if (!lockIds.isEmpty()) {
            repository.findAllByIdForUpdate(lockIds);
        }

        Task moved = getForUpdate(id);
        long previousActivityId = latestActivityId(id);
        if (completionTransition != null) {
            boolean eligible = completionTransition == CompletionTransition.REOPEN
                    ? moved.getStatus() == TaskStatus.COMPLETED && status != TaskStatus.COMPLETED
                    : moved.getStatus().isBackwardBoardMoveTo(status);
            if (!eligible) {
                throw new BoardMoveRejectedException("This task is no longer eligible for that completion change. Refresh the board and try again.");
            }
        }
        List<Task> boardTasks = forBoard(date);
        if (boardTasks.stream().noneMatch(task -> task.getId().equals(id))) {
            throw new ResourceNotFoundException("Task is no longer on this board");
        }

        TaskStatus destinationStatus = moved.getStatus() == TaskStatus.COMPLETED && status != TaskStatus.COMPLETED
                && completionTransition != CompletionTransition.REMOVE_COMPLETION ? TaskStatus.YET_TO_START : status;
        List<Task> destination = new ArrayList<>(boardTasks.stream()
                .filter(task -> task.getStatus().getBoardColumn() == destinationStatus.getBoardColumn() && !task.getId().equals(id))
                .toList());
        int position = destination.size();
        Long anchor = destinationStatus.getBoardColumn() == status.getBoardColumn() ? (before != null ? before : after) : null;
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

        TaskActivity statusActivity = null;
        if (completionTransition == CompletionTransition.REMOVE_COMPLETION) {
            rollBackStatus(moved, status, previousActivityId);
        } else if (moved.getStatus() != status) {
            statusActivity = changeStatus(moved, status, completionNote, previousActivityId, occurredAt);
        }
        if (pastBoard) return statusActivity;
        destination.add(position, moved);
        for (int i = 0; i < destination.size(); i++) {
            Task ordered = destination.get(i);
            if (entityManager != null && !entityManager.contains(ordered)) ordered = repository.getReferenceById(ordered.getId());
            ordered.setBoardPosition(i);
        }
        return statusActivity;
    }

    public Set<TaskStatus> rollbackTargets(Long taskId) {
        return rollbackTargets(taskId, false);
    }

    public Set<TaskStatus> boardRollbackTargets(Task task) {
        return rollbackTargets(task.getId(), task.getStatus() != TaskStatus.COMPLETED);
    }

    private Set<TaskStatus> rollbackTargets(Long taskId, boolean currentIterationOnly) {
        if (activityRepository == null || taskId == null) {
            return EnumSet.noneOf(TaskStatus.class);
        }
        EnumSet<TaskStatus> targets = EnumSet.noneOf(TaskStatus.class);
        for (TaskActivity event : activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId)) {
            var action = event.getAction();
            if (currentIterationOnly && action == TaskActivity.Action.COMPLETED) break;
            if ((action == TaskActivity.Action.CREATED || action == TaskActivity.Action.STATUS_CHANGED)
                    && event.getStatus() != null && event.getStatus() != TaskStatus.COMPLETED) {
                targets.add(event.getStatus());
            }
            if ((action == TaskActivity.Action.STATUS_CHANGED || action == TaskActivity.Action.COMPLETED)
                    && event.getPreviousStatus() != null && event.getPreviousStatus() != TaskStatus.COMPLETED) {
                targets.add(event.getPreviousStatus());
            }
        }
        return targets;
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
        LocalDateTime before = (to == null || !to.isBefore(LocalDate.of(9999, 12, 31)))
                ? LocalDate.of(9999, 12, 31).atStartOfDay()
                : to.plusDays(1).atStartOfDay();
        return repository.searchCompleted(normalizeQuery(query), categoryId, start, before);
    }

    @Transactional
    public Task save(Task task) {
        boolean isNew = task.getId() == null;
        validateDates(task);
        synchronizeCompletion(task, task.getStatus());
        Task saved = repository.save(task);
        if (isNew) {
            if (saved.getStatus() == TaskStatus.COMPLETED) {
                recordIterationCompletion(saved, saved.getIteration(), saved.getCompletedAt(), saved.getCompletionNote());
            }
            repository.flush();
            LocalDateTime createdAt = saved.getCreatedAt() != null ? saved.getCreatedAt() : LocalDateTime.now();
            syncOrRecordActivity(saved, 0L, TaskActivity.Action.CREATED, saved.getStatus(), null,
                    createdAt, null);
            if (saved.getStatus() == TaskStatus.IN_PROGRESS) {
                syncOrRecordActivity(saved, 0L, TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS,
                        null, createdAt, null);
            }
            if (saved.getStatus() == TaskStatus.COMPLETED) {
                syncOrRecordActivity(saved, 0L, TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED, null,
                        saved.getCompletedAt() != null ? saved.getCompletedAt() : LocalDateTime.now(), saved.getCompletionNote());
            }
        }
        return saved;
    }

    @Transactional
    public Task save(Task task, TaskStatus status, String completionNote) {
        return save(task, status, completionNote, CompletionTransition.REOPEN);
    }

    @Transactional
    public Task save(Task task, TaskStatus status, String completionNote, CompletionTransition completionTransition) {
        if (task.getId() == null) {
            task.setStatus(status != null ? status : TaskStatus.YET_TO_START);
            if (task.getStatus() == TaskStatus.COMPLETED && completionNote != null && !completionNote.isBlank()) {
                task.setCompletionNote(completionNote.trim());
            } else {
                task.setCompletionNote(null);
            }
            synchronizeCompletion(task, task.getStatus());
            return save(task);
        }
        validateDates(task);
        Task saved = getForUpdate(task.getId());
        long previousActivityId = latestActivityId(saved.getId());
        TaskStatus targetStatus = status != null ? status : saved.getStatus();
        boolean reopening = saved.getStatus() == TaskStatus.COMPLETED && targetStatus != TaskStatus.COMPLETED;
        String submittedNotes = task.getDescription();
        boolean hasNewNotes = !java.util.Objects.equals(saved.getDescription(), submittedNotes);
        LocalDate previousPlannedDate = saved.getPlannedDate();
        LocalDate previousDeadline = saved.getDeadline();
        saved.setName(task.getName());
        if (!reopening) saved.setDescription(submittedNotes);
        if (!java.util.Objects.equals(saved.getPlannedDate(), task.getPlannedDate())
                || saved.getStatus().getBoardColumn() != targetStatus.getBoardColumn()) {
            saved.setBoardPosition(null);
        }
        saved.setPlannedDate(task.getPlannedDate());
        saved.setDeadline(task.getDeadline());
        saved.setPriority(task.getPriority());
        saved.setCategory(task.getCategory());

        String normalizedNote = targetStatus == TaskStatus.COMPLETED && completionNote != null && !completionNote.isBlank()
                ? completionNote.trim()
                : null;
        if (saved.getStatus() == targetStatus) {
            saved.setCompletionNote(normalizedNote);
            if (targetStatus == TaskStatus.COMPLETED) {
                syncCompletedIterationAndActivityNote(saved, normalizedNote);
            }
        } else if (reopening && completionTransition == CompletionTransition.REMOVE_COMPLETION) {
            rollBackStatus(saved, targetStatus, previousActivityId);
            saved.setDescription(submittedNotes);
            saved.setCompletionNote(null);
        } else {
            if (saved.getStatus() != TaskStatus.COMPLETED) {
                saved.setCompletionNote(normalizedNote);
            }
            changeStatus(saved, targetStatus, normalizedNote, previousActivityId, null, previousPlannedDate, previousDeadline);
            if (reopening && targetStatus != TaskStatus.YET_TO_START) {
                changeStatus(saved, targetStatus, null, latestActivityId(saved.getId()), null, null, null);
            }
            if (reopening && hasNewNotes) saved.setDescription(submittedNotes);
        }
        return saved;
    }

    private void syncCompletedIterationAndActivityNote(Task task, String completionNote) {
        String normalized = completionNote == null || completionNote.isBlank() ? null : completionNote.trim();
        task.setCompletionNote(normalized);
        if (taskIterations != null) {
            recordIterationCompletion(task, task.getIteration(), task.getCompletedAt(), normalized)
                    .setCompletionNote(normalized);
        }
        if (activityRepository == null || task.getId() == null) {
            return;
        }
        List<TaskActivity> events = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId());
        for (TaskActivity event : events) {
            if (event.getAction() == TaskActivity.Action.COMPLETED
                    && (task.getCompletedAt() == null || task.getCompletedAt().equals(event.getOccurredAt()))) {
                event.setNote(normalized);
                activityRepository.save(event);
                break;
            }
        }
    }

    private void validateDates(Task task) {
        if (task.getDeadline() != null && task.getPlannedDate() != null
                && task.getDeadline().isBefore(task.getPlannedDate())) {
            throw new IllegalArgumentException("Deadline cannot be earlier than the planned date");
        }
    }

    @Transactional
    public void updateDescription(Long id, String description) {
        if (description != null && description.length() > Task.MAX_DESCRIPTION_LENGTH) {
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
            if (task.getStatus() != TaskStatus.COMPLETED) {
                changeStatus(task, TaskStatus.COMPLETED, null, latestActivityId(id));
            }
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
        updateStatus(id, status, completionNote);
    }

    /**
     * Updates a task's status and returns the activity entry recorded for the transition, if any.
     */
    @Transactional
    public TaskActivity updateStatus(Long id, TaskStatus status, String completionNote) {
        return updateStatus(id, status, completionNote, null);
    }

    /**
     * Updates a task's status at a specific time and returns the activity entry recorded for the transition, if any.
     */
    @Transactional
    public TaskActivity updateStatus(Long id, TaskStatus status, String completionNote, LocalDateTime occurredAt) {
        Task task = getForUpdate(id);
        TaskStatus previousColumn = task.getStatus().getBoardColumn();
        TaskActivity event = changeStatus(task, status, completionNote, latestActivityId(id), occurredAt);
        if (previousColumn != task.getStatus().getBoardColumn()) {
            task.setBoardPosition(null);
        }
        return event;
    }

    @Transactional
    public void restoreStatusBeforeCompletion(Long id, TaskStatus status) {
        Task task = getForUpdate(id);
        if (task.getStatus().getBoardColumn() != TaskStatus.COMPLETED
                || status.getBoardColumn() == TaskStatus.COMPLETED) {
            throw new BoardMoveRejectedException("This task is no longer eligible for that completion change.");
        }
        rollBackStatus(task, status, latestActivityId(id));
        task.setBoardPosition(null);
    }

    private TaskActivity changeStatus(Task task, TaskStatus status, String completionNote, long previousActivityId) {
        return changeStatus(task, status, completionNote, previousActivityId, null);
    }

    private TaskActivity changeStatus(Task task, TaskStatus status, String completionNote,
                                      long previousActivityId, LocalDateTime occurredAt) {
        return changeStatus(task, status, completionNote, previousActivityId, occurredAt, task.getPlannedDate(), task.getDeadline());
    }

    private TaskActivity changeStatus(Task task, TaskStatus status, String completionNote,
                                      long previousActivityId, LocalDateTime occurredAt,
                                      LocalDate previousPlannedDate, LocalDate previousDeadline) {
        TaskStatus previous = task.getStatus();
        if (previous == TaskStatus.COMPLETED && status != TaskStatus.COMPLETED) {
            return startIteration(task, previousActivityId, occurredAt, previousPlannedDate, previousDeadline);
        }
        if ((status == TaskStatus.COMPLETED || status == TaskStatus.BLOCKED
                || (previous == TaskStatus.IN_PROGRESS && status == TaskStatus.YET_TO_START))
                && task.getTimerStatus() != TaskTimerStatus.STOPPED) {
            LocalDateTime transitionTime = occurredAt != null ? occurredAt : LocalDateTime.now();
            if (status == TaskStatus.YET_TO_START) {
                if (task.getTimerStatus() == TaskTimerStatus.RUNNING) {
                    pauseTaskTimer(task, transitionTime);
                }
            } else {
                String defaultNote = status == TaskStatus.COMPLETED ? "Completed task" : "Task blocked/closed";
                stopTimer(task, task.getTimerSessionNote() == null ? defaultNote : null, transitionTime);
            }
        }
        task.setStatus(status);
        if (completionNote != null && !completionNote.isBlank()) task.setCompletionNote(completionNote.trim());
        synchronizeCompletion(task, status, previous != TaskStatus.COMPLETED ? occurredAt : null);
        if (status == TaskStatus.COMPLETED) {
            recordIterationCompletion(task, task.getIteration(), task.getCompletedAt(), task.getCompletionNote());
            repository.flush();
            if (previous != status) {
                LocalDateTime completedTime = task.getCompletedAt() != null ? task.getCompletedAt() : occurredAt;
                TaskActivity event = syncOrRecordActivity(task, previousActivityId, TaskActivity.Action.COMPLETED,
                        TaskStatus.COMPLETED, previous, completedTime, task.getCompletionNote());
                if (event != null && completedTime != null && !completedTime.equals(event.getOccurredAt())) {
                    event.setOccurredAt(completedTime);
                    event = activityRepository.save(event);
                }
                return event;
            }
            return null;
        } else if (previous != status) {
            repository.flush();
            LocalDateTime eventTime = occurredAt != null ? occurredAt : task.getUpdatedAt();
            TaskActivity event = syncOrRecordActivity(task, previousActivityId, TaskActivity.Action.STATUS_CHANGED,
                    status, previous, eventTime, task.getCompletionNote());
            if (event != null && occurredAt != null && !occurredAt.equals(event.getOccurredAt())) {
                event.setOccurredAt(occurredAt);
                event = activityRepository.save(event);
            }
            return event;
        }
        return null;
    }

    @Transactional
    public Task lockForTimelineEdit(Long id) {
        return getForUpdate(id);
    }

    private Task getForUpdate(Long id) {
        return repository.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Task not found"));
    }

    @Transactional
    public TaskActivity reopenFromTimeline(Task task, LocalDateTime startedAt) {
        return startIteration(task, latestActivityId(task.getId()), startedAt);
    }

    @Transactional
    public void correctMilestoneDate(TaskActivity event, LocalDateTime correctedAt) {
        if (event == null || correctedAt == null) return;
        LocalDateTime previousAt = event.getOccurredAt();
        if (correctedAt.equals(previousAt)) return;

        Long taskId = event.getTaskId();
        if (event.getAction() == TaskActivity.Action.CREATED) {
            Task task = getForUpdate(taskId);
            if (task.getIteration() == 1 && previousAt.equals(task.getCreatedAt())) {
                syncPlannedDateWithStart(task, previousAt, correctedAt);
            }
            repository.correctCreatedAt(taskId, previousAt, correctedAt);
            if (event.getStatus() == TaskStatus.IN_PROGRESS && activityRepository != null) {
                activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                        .filter(item -> item.getAction() == TaskActivity.Action.STATUS_CHANGED
                                && item.getStatus() == TaskStatus.IN_PROGRESS && item.getPreviousStatus() == null
                                && previousAt.equals(item.getOccurredAt()))
                        .forEach(item -> item.setOccurredAt(correctedAt));
            }
            if (taskIterations != null) {
                taskIterations.findByTaskIdAndIterationNumber(taskId, 1)
                        .filter(iteration -> previousAt.equals(iteration.getStartedAt()))
                        .ifPresent(iteration -> iteration.setStartedAt(correctedAt));
            }
        } else if (event.getAction() == TaskActivity.Action.COMPLETED) {
            Task task = getForUpdate(taskId);
            if (task.getIteration() > 1) {
                Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
                int iteration = resolveActivityIteration(event, starts, iterationsForTask(taskId));
                LocalDateTime start = starts.get(iteration);
                LocalDateTime next = starts.get(iteration + 1);
                if ((start != null && correctedAt.isBefore(start)) || (next != null && !correctedAt.isBefore(next))) {
                    throw new IllegalArgumentException("The completion date must remain within Iteration " + iteration + ".");
                }
            }
            if (previousAt.equals(task.getCompletedAt())) task.setCompletedAt(correctedAt);
            for (TaskIteration iteration : iterationsForTask(taskId)) {
                if (previousAt.equals(iteration.getCompletedAt())) iteration.setCompletedAt(correctedAt);
            }
        } else if (event.getAction() == TaskActivity.Action.STATUS_CHANGED && event.getStatus() == TaskStatus.YET_TO_START) {
            Task task = getForUpdate(taskId);
            for (TaskIteration iteration : iterationsForTask(taskId)) {
                if (iteration.getIterationNumber() > 1 && previousAt.equals(iteration.getStartedAt())) {
                    validateIterationStartCorrection(task, iteration, event, correctedAt);
                    if (iteration.getIterationNumber() == task.getIteration()) {
                        syncPlannedDateWithStart(task, previousAt, correctedAt);
                    }
                    iteration.setStartedAt(correctedAt);
                }
            }
        }

        event.setOccurredAt(correctedAt);
    }

    private void validateIterationStartCorrection(Task task, TaskIteration iteration,
                                                  TaskActivity milestone, LocalDateTime correctedAt) {
        int number = iteration.getIterationNumber();
        LocalDateTime previousAt = milestone.getOccurredAt();
        Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
        LocalDateTime previousStart = starts.get(number - 1);
        LocalDateTime nextStart = starts.get(number + 1);
        boolean crossesBoundary = (previousStart != null && !correctedAt.isAfter(previousStart))
                || (nextStart != null && !correctedAt.isBefore(nextStart));
        boolean crossesActivity = activityRepository != null
                && activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId()).stream()
                .filter(event -> !java.util.Objects.equals(event.getId(), milestone.getId()))
                .filter(event -> event.getAction() != TaskActivity.Action.DELETED
                        && event.getAction() != TaskActivity.Action.RESTORED)
                .anyMatch(event -> crossesIterationStart(event.getOccurredAt(), previousAt, correctedAt));
        boolean crossesSession = timeLogsForTask(task.getId()).stream()
                .anyMatch(log -> crossesIterationStart(log.getStartedAt(), previousAt, correctedAt)
                        || crossesIterationStart(log.getEndedAt(), previousAt, correctedAt));
        LocalDateTime previousCompletion = taskIterations.findByTaskIdAndIterationNumber(task.getId(), number - 1)
                .map(TaskIteration::getCompletedAt).orElse(null);
        if (crossesBoundary || crossesActivity || crossesSession
                || (previousCompletion != null && !correctedAt.isAfter(previousCompletion))
                || (iteration.getCompletedAt() != null && correctedAt.isAfter(iteration.getCompletedAt()))) {
            throw new IllegalArgumentException("The iteration start cannot move across recorded activity or another iteration.");
        }
    }

    private boolean crossesIterationStart(LocalDateTime time, LocalDateTime oldStart, LocalDateTime newStart) {
        return time != null && (time.isBefore(oldStart) != time.isBefore(newStart));
    }

    private void syncPlannedDateWithStart(Task task, LocalDateTime previousAt, LocalDateTime correctedAt) {
        LocalDate correctedDay = correctedAt.toLocalDate();
        if (correctedDay.equals(previousAt.toLocalDate()) || correctedDay.equals(task.getPlannedDate())) return;
        if (task.getDeadline() != null && task.getDeadline().isBefore(correctedDay)) {
            throw new IllegalArgumentException("The planned date cannot be after the due date.");
        }
        task.setPlannedDate(correctedDay);
        task.setBoardPosition(null);
    }

    @Transactional
    public void deleteTimelineActivity(Long taskId, Long activityId) {
        Task task = getForUpdate(taskId);
        TaskActivity event = activityRepository.findById(activityId)
                .filter(item -> taskId.equals(item.getTaskId()))
                .orElseThrow(() -> new ResourceNotFoundException("Timeline entry not found"));
        if (!event.isTimelineDeletable(task)) {
            throw new IllegalArgumentException("This timeline milestone cannot be deleted.");
        }
        if (task.getIteration() > 1) {
            Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
            int eventIter = resolveIterationForTimestamp(event.getOccurredAt(), starts);
            boolean isIterationStart = event.getAction() == TaskActivity.Action.STATUS_CHANGED
                    && event.getStatus() == TaskStatus.YET_TO_START
                    && event.getOccurredAt() != null
                    && event.getOccurredAt().equals(starts.get(eventIter));
            if (eventIter < task.getIteration() || isIterationStart) {
                throw new IllegalArgumentException("This timeline milestone cannot be deleted.");
            }
        }
        if (event.getAction() != TaskActivity.Action.STATUS_CHANGED && event.getAction() != TaskActivity.Action.COMPLETED) {
            activityRepository.delete(event);
            return;
        }

        var transitions = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                .filter(item -> item.getAction() == TaskActivity.Action.CREATED
                        || item.getAction() == TaskActivity.Action.STATUS_CHANGED
                        || item.getAction() == TaskActivity.Action.COMPLETED)
                .toList();
        int first = transitions.indexOf(event);
        int last = first;
        while (first > 0 && event.matchesStatusTransition(transitions.get(first - 1))) first--;
        while (last + 1 < transitions.size() && event.matchesStatusTransition(transitions.get(last + 1))) last++;
        var removed = transitions.subList(first, last + 1);
        var previous = removed.stream().map(TaskActivity::getPreviousStatus).filter(Objects::nonNull).findFirst()
                .orElse(last + 1 < transitions.size() ? transitions.get(last + 1).getStatus() : TaskStatus.YET_TO_START);
        if (previous == null || previous == TaskStatus.COMPLETED) {
            throw new IllegalArgumentException("This timeline milestone cannot be deleted.");
        }
        if (first > 0 && event.getAction() == TaskActivity.Action.COMPLETED) {
            throw new IllegalArgumentException("This timeline milestone cannot be deleted.");
        }
        if (first > 0) {
            // Connect the next transition to the status that preceded the deleted entry.
            TaskActivity next = transitions.get(first - 1);
            next.setPreviousStatus(previous);
        } else if (task.getStatus() == event.getStatus() || event.getAction() == TaskActivity.Action.COMPLETED) {
            if (previous != TaskStatus.IN_PROGRESS && task.getTimerStatus() != TaskTimerStatus.STOPPED) {
                throw new IllegalArgumentException("Stop the work timer before deleting this status update.");
            }
            task.setStatus(previous);
            if (event.getAction() == TaskActivity.Action.COMPLETED) {
                task.setCompletedAt(null);
                task.setCompletionNote(null);
                if (taskIterations != null) {
                    taskIterations.findByTaskIdAndIterationNumber(taskId, task.getIteration()).ifPresent(iteration -> {
                        iteration.setCompletedAt(null);
                        iteration.setCompletionNote(null);
                    });
                }
            }
            flushWithoutTaskActivity();
        }
        activityRepository.deleteAll(removed);
    }

    public List<TaskIteration> iterationsForTask(Long taskId) {
        return taskIterations != null ? taskIterations.findByTaskIdOrderByIterationNumberAsc(taskId) : List.of();
    }

    public void populateActivityIterations(List<TaskActivity> activities) {
        if (activities == null || activities.isEmpty()) return;
        List<Long> taskIds = activities.stream().map(TaskActivity::getTaskId).filter(Objects::nonNull).distinct().toList();
        if (taskIds.isEmpty()) return;
        Map<Long, Task> tasksById = findByIds(taskIds).stream()
                .collect(Collectors.toMap(Task::getId, task -> task));
        Map<Long, List<TaskActivity>> activitiesByTask = activities.stream()
                .filter(item -> item.getTaskId() != null)
                .collect(Collectors.groupingBy(TaskActivity::getTaskId));

        for (Map.Entry<Long, List<TaskActivity>> entry : activitiesByTask.entrySet()) {
            Task task = tasksById.get(entry.getKey());
            if (task == null || task.getIteration() <= 1) continue;
            List<TaskIteration> iterations = iterationsForTask(task.getId());
            Map<Integer, LocalDateTime> starts = buildIterationStartMap(task, iterations);
            for (TaskActivity activity : entry.getValue()) {
                int iteration = resolveActivityIteration(activity, starts, iterations);
                activity.setIterationNumber(iteration);
                activity.setReopenedIteration(task.getStatus() != TaskStatus.COMPLETED
                        && iteration == task.getIteration());
            }
        }
    }

    public List<TaskTableRow> tableRowsForDay(List<Task> currentTasks, LocalDate day) {
        List<TaskTableRow> rawRows = new ArrayList<>(currentTasks.stream().map(TaskTableRow::current).toList());
        if (taskIterations != null) {
            var currentIds = currentTasks.stream().map(Task::getId).collect(Collectors.toSet());
            for (TaskIteration iteration : taskIterations.findTableIterationsForDay(day.atStartOfDay(), day.plusDays(1).atStartOfDay())) {
                Task task = iteration.getTask();
                if (iteration.getIterationNumber() < task.getIteration()) {
                    int existingIdx = -1;
                    for (int idx = 0; idx < rawRows.size(); idx++) {
                        TaskTableRow existing = rawRows.get(idx);
                        if (!existing.historical()
                                && Objects.equals(existing.task().getId(), task.getId())
                                && existing.iteration() == iteration.getIterationNumber()) {
                            existingIdx = idx;
                            break;
                        }
                    }
                    if (existingIdx >= 0) {
                        rawRows.set(existingIdx, new TaskTableRow(task, iteration));
                    } else {
                        rawRows.add(new TaskTableRow(task, iteration));
                    }
                } else if (currentIds.add(task.getId())) {
                    rawRows.add(TaskTableRow.current(task));
                }
            }
        }
        return withIterationLoggedSeconds(rawRows);
    }

    public List<TaskTableRow> withIterationLoggedSeconds(List<TaskTableRow> rawRows) {
        if (timeLogs == null || rawRows == null || rawRows.isEmpty()) {
            return rawRows;
        }
        Map<Long, Map<Integer, Long>> iterationSecondsCache = new HashMap<>();
        List<TaskTableRow> enriched = new ArrayList<>(rawRows.size());
        for (TaskTableRow row : rawRows) {
            Task task = row.task();
            if (!row.historical() && task.getIteration() <= 1) {
                enriched.add(new TaskTableRow(task, null, task.getTotalTimeSpentSeconds()));
                continue;
            }
            Long taskId = task.getId();
            Map<Integer, Long> perIteration = iterationSecondsCache.computeIfAbsent(taskId, id -> computeIterationSeconds(task));
            long baseSeconds = perIteration.getOrDefault(row.iteration(), 0L);
            if (!row.historical() && task.getTimerStatus() != TaskTimerStatus.STOPPED) {
                baseSeconds += task.getActiveSessionSeconds(LocalDateTime.now());
            }
            enriched.add(new TaskTableRow(task, row.past(), baseSeconds));
        }
        return enriched;
    }

    private Map<Integer, Long> computeIterationSeconds(Task task) {
        Map<Integer, Long> totals = new HashMap<>();
        if (task.getId() == null) return totals;
        Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
        for (TaskTimeLog log : timeLogsForTask(task.getId())) {
            int iter = resolveIterationForTimestamp(log.getStartedAt(), starts);
            totals.merge(iter, log.getDurationSeconds(), Long::sum);
        }
        return totals;
    }

    @Transactional
    public Task startRework(Long id, LocalDate newPlannedDate, LocalDate newDeadline, String notes) {
        String newNotes = notes == null ? "" : notes.strip();
        if (newNotes.length() > Task.MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("Use 3,000 characters or fewer for iteration notes.");
        }
        Task task = getForUpdate(id);
        long previousActivityId = latestActivityId(id);
        if (task.getTimerStatus() != TaskTimerStatus.STOPPED) {
            stopTimer(task, "Started rework");
        }
        LocalDate previousPlannedDate = task.getPlannedDate();
        LocalDate previousDeadline = task.getDeadline();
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
        startIteration(task, previousActivityId, null, previousPlannedDate, previousDeadline);
        if (!newNotes.isEmpty()) task.setDescription(newNotes);
        return task;
    }

    private void rollBackStatus(Task task, TaskStatus status, long previousActivityId) {
        List<TaskActivity> removed = new ArrayList<>();
        LocalDateTime cutoff = null;
        for (TaskActivity event : activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId())) {
            var action = event.getAction();
            if (task.getStatus() != TaskStatus.COMPLETED && action == TaskActivity.Action.COMPLETED) break;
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
        flushWithoutTaskActivity();
        // Fallback cleanup if PostgreSQL's task_activity_trigger recorded the update on flush.
        if (activityRepository != null) {
            List<TaskActivity> triggerEvents = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId())
                    .stream()
                    .filter(event -> event.getId() != null && event.getId() > previousActivityId)
                    .toList();
            if (!triggerEvents.isEmpty()) {
                activityRepository.deleteAll(triggerEvents);
            }
        }
    }

    private void flushWithoutTaskActivity() {
        boolean postgres = isPostgresDatabase();
        if (postgres) {
            setTaskActivitySuppressed(true);
        }
        repository.flush();
        if (postgres) {
            setTaskActivitySuppressed(false);
        }
    }

    private void setTaskActivitySuppressed(boolean suppressed) {
        entityManager.unwrap(Session.class).doWork(connection -> {
            try (var statement = connection.prepareStatement("select set_config('focus.skip_task_activity', ?, true)")) {
                statement.setString(1, Boolean.toString(suppressed));
                statement.execute();
            }
        });
    }

    private boolean isPostgresDatabase() {
        if (entityManager == null) {
            return false;
        }
        Boolean cached = postgresDatabase;
        if (cached != null) {
            return cached;
        }
        boolean detected = entityManager.unwrap(Session.class).doReturningWork(connection -> {
            String name = connection.getMetaData().getDatabaseProductName();
            return name != null && name.toLowerCase(java.util.Locale.ROOT).contains("postgres");
        });
        postgresDatabase = detected;
        return detected;
    }

    private TaskActivity startIteration(Task task, long previousActivityId, LocalDateTime occurredAt) {
        return startIteration(task, previousActivityId, occurredAt, task.getPlannedDate(), task.getDeadline());
    }

    private TaskActivity startIteration(Task task, long previousActivityId, LocalDateTime occurredAt,
                                        LocalDate previousPlannedDate, LocalDate previousDeadline) {
        if (occurredAt != null && task.getCompletedAt() != null && occurredAt.isBefore(task.getCompletedAt())) {
            throw new IllegalArgumentException("The new iteration cannot start before the previous iteration completed.");
        }
        LocalDateTime startedAt = occurredAt != null ? occurredAt : LocalDateTime.now();
        if (occurredAt == null && task.getCompletedAt() != null && !startedAt.isAfter(task.getCompletedAt())) {
            startedAt = task.getCompletedAt().plusNanos(1_000_000);
        }
        TaskStatus previous = task.getStatus();
        beginNewIteration(task, startedAt, previousPlannedDate, previousDeadline);
        task.setBoardPosition(null);
        repository.flush();
        TaskActivity event = syncOrRecordActivity(task, previousActivityId, TaskActivity.Action.STATUS_CHANGED,
                TaskStatus.YET_TO_START, previous, startedAt, null);
        if (event != null && !startedAt.equals(event.getOccurredAt())) {
            event.setOccurredAt(startedAt);
            activityRepository.save(event);
        }
        return event;
    }

    private void beginNewIteration(Task task, LocalDateTime startedAt, LocalDate previousPlannedDate, LocalDate previousDeadline) {
        int previousIteration = task.getIteration();
        if (taskIterations != null) {
            TaskIteration previous = task.getStatus() == TaskStatus.COMPLETED
                    ? recordIterationCompletion(task, previousIteration, task.getCompletedAt(), task.getCompletionNote())
                    : findOrCreateIteration(task, previousIteration);
            if (previous != null) {
                previous.setTaskNotes(task.getDescription());
                if (previousPlannedDate != null || previous.getPlannedDate() == null) {
                    previous.setPlannedDate(previousPlannedDate);
                    previous.setDeadline(previousDeadline);
                }
                taskIterations.save(previous);
            }
        }

        task.setDescription(null);
        task.setIteration(previousIteration + 1);
        task.setStatus(TaskStatus.YET_TO_START);
        task.setCompletedAt(null);
        task.setCompletionNote(null);

        if (taskIterations != null) {
            TaskIteration iteration = new TaskIteration();
            iteration.setTask(task);
            iteration.setIterationNumber(task.getIteration());
            iteration.setStartedAt(startedAt);
            iteration.setPlannedDate(task.getPlannedDate());
            iteration.setDeadline(task.getDeadline());
            taskIterations.save(iteration);
        }
    }

    private TaskIteration recordIterationCompletion(Task task, int iteration, LocalDateTime completedAt, String note) {
        if (taskIterations == null) return null;
        TaskIteration record = taskIterations.findByTaskIdAndIterationNumber(task.getId(), iteration)
                .orElseGet(() -> {
                    TaskIteration iter = new TaskIteration();
                    iter.setTask(task);
                    iter.setIterationNumber(iteration);
                    iter.setStartedAt(task.getCreatedAt() != null ? task.getCreatedAt() : LocalDateTime.now());
                    iter.setPlannedDate(task.getPlannedDate());
                    iter.setDeadline(task.getDeadline());
                    return iter;
                });
        if (iteration == task.getIteration()) {
            record.setPlannedDate(task.getPlannedDate());
            record.setDeadline(task.getDeadline());
        }
        record.setCompletedAt(completedAt != null ? completedAt : LocalDateTime.now());
        if (note != null && !note.isBlank()) record.setCompletionNote(note);
        taskIterations.save(record);
        return record;
    }

    @Transactional
    public void archive(Long id) {
        Task task = getForUpdate(id);
        stopTimer(task, null);
        task.setArchived(true);
    }

    @Transactional
    public void unarchive(Long id) {
        Task task = getForUpdate(id);
        task.setArchived(false);
    }

    @Transactional
    public void delete(Long id) {
        Task task = getForUpdate(id);
        if (task.getTimerStatus() != TaskTimerStatus.STOPPED) {
            stopTimer(task, "Task deleted");
        }
        if (!isPostgresDatabase()) {
            recordActivity(task, TaskActivity.Action.DELETED, task.getStatus(), null, LocalDateTime.now(), null);
        }
        if (taskIterations != null) {
            taskIterations.deleteByTaskId(id);
        }
        if (timeLogs != null) {
            timeLogs.deleteByTaskId(id);
        }
        repository.delete(task);
    }

    @Transactional(readOnly = true)
    public String workspaceTaskRevision() {
        var rows = repository.findTaskRevisionRows();
        var revision = new StringBuilder();
        for (Object[] row : rows) {
            revision.append(row[0]).append(':').append(row[1]).append(';');
        }
        return DigestUtils.md5DigestAsHex(
                revision.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Transactional
    public Task startTimer(Long taskId) {
        return startTimer(taskId, null);
    }

    @Transactional
    public Task startTimer(Long taskId, String note) {
        Task task = getForUpdate(taskId);
        if (task.isArchived()) {
            throw new IllegalArgumentException("Unarchive this task before starting its timer.");
        }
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
            LocalDateTime effectiveNow = now.isBefore(task.getTimerStartedAt()) ? task.getTimerStartedAt() : now;
            if (task.getTimerSessionStartedAt() == null) {
                task.setTimerSessionStartedAt(task.getTimerStartedAt().minusSeconds(task.getTimerAccumulatedSeconds()));
            }
            var daily = task.getTimerDailySeconds();
            var intervals = task.recordedTimerIntervals();
            intervals.add(new TimerInterval(task.getTimerStartedAt(), effectiveNow));
            task.setTimerIntervals(intervals);
            TimerDailySeconds.addInterval(daily, task.getTimerStartedAt(), effectiveNow);
            task.setTimerDailySeconds(daily);
            task.setTimerAccumulatedSeconds(task.getActiveSessionSeconds(effectiveNow));
        }
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerStartedAt(null);
    }

    @Transactional
    public Task stopTimer(Long taskId, String note) {
        return stopTimer(getForUpdate(taskId), note);
    }

    @Transactional
    public Task stopTimerAt(Long taskId, String note, LocalDateTime stoppedAt) {
        return stopTimer(getForUpdate(taskId), note, stoppedAt);
    }

    private Task stopTimer(Task task, String note) {
        return stopTimer(task, note, LocalDateTime.now());
    }

    private Task stopTimer(Task task, String note, LocalDateTime now) {
        if (task.getTimerStatus() == TaskTimerStatus.STOPPED) {
            return task;
        }
        note = normalizeSessionNote(note);
        if (note == null) note = task.getTimerSessionNote();
        LocalDateTime effectiveNow = now;
        if (task.getTimerStatus() == TaskTimerStatus.RUNNING
                && task.getTimerStartedAt() != null && effectiveNow.isBefore(task.getTimerStartedAt())) {
            effectiveNow = task.getTimerStartedAt();
        } else if (task.getTimerStatus() == TaskTimerStatus.PAUSED) {
            if (task.getTimerSessionStartedAt() != null && effectiveNow.isBefore(task.getTimerSessionStartedAt())) {
                effectiveNow = task.getTimerSessionStartedAt();
            }
            for (TimerInterval interval : task.recordedTimerIntervals()) {
                if (interval.end() != null && effectiveNow.isBefore(interval.end())) {
                    effectiveNow = interval.end();
                }
            }
        }
        long sessionSeconds = task.getActiveSessionSeconds(effectiveNow);
        var daily = task.getTimerDailySeconds();
        var intervals = task.recordedTimerIntervals();
        if (task.getTimerStatus() == TaskTimerStatus.RUNNING) {
            TimerDailySeconds.addInterval(daily, task.getTimerStartedAt(), effectiveNow);
            if (task.getTimerStartedAt() != null) intervals.add(new TimerInterval(task.getTimerStartedAt(), effectiveNow));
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
            if (startedAt.isAfter(effectiveNow)) startedAt = effectiveNow;
            TaskTimeLog log = new TaskTimeLog(task, startedAt, effectiveNow, recordedSeconds, note);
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
        if (timeLogs == null) {
            throw new ResourceNotFoundException("Work session not found");
        }
        TaskTimeLog session = timeLogs.findByIdAndTaskId(sessionId, taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Work session not found"));
        session.setNote(normalizeSessionNote(note));
    }

    @Transactional
    public void deleteSession(Long taskId, Long sessionId) {
        if (timeLogs == null) {
            throw new ResourceNotFoundException("Work session not found");
        }
        Task task = getForUpdate(taskId);
        TaskTimeLog session = timeLogs.findByIdAndTaskId(sessionId, taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Work session not found"));
        task.setTotalTimeSpentSeconds(Math.max(0L, task.getTotalTimeSpentSeconds() - session.getDurationSeconds()));
        if (activityRepository != null) {
            var matchingEvents = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                    .filter(event -> event.getAction() == TaskActivity.Action.SESSION
                            && (event.getOccurredAt().equals(session.getStartedAt())
                                || event.getOccurredAt().equals(session.getEndedAt())))
                    .toList();
            activityRepository.deleteAll(matchingEvents);
        }
        timeLogs.delete(session);
    }

    @Transactional
    public void updateSession(Long taskId, Long sessionId, LocalDateTime startedAt, LocalDateTime endedAt, String note) {
        if (startedAt == null || endedAt == null) {
            throw new IllegalArgumentException("Start and end time are required.");
        }
        if (endedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("End time must be on or after start time.");
        }
        if (timeLogs == null) {
            throw new ResourceNotFoundException("Work session not found");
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
        if (task.getIteration() > 1 && taskIterations != null) {
            Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
            int originalIteration = resolveIterationForTimestamp(session.getStartedAt(), starts);
            int startIter = resolveIterationForTimestamp(startedAt, starts);
            int endIter = resolveIterationForTimestamp(endedAt, starts);
            if (startIter != originalIteration || endIter != originalIteration) {
                throw new IllegalArgumentException("Work session times must remain within Iteration " + originalIteration + ".");
            }
        }
        long oldDuration = session.getDurationSeconds();
        List<TimerInterval> updatedIntervals = adjustSessionIntervals(session.getTimerIntervals(), startedAt, endedAt);
        long newDuration = 0L;
        java.util.Map<LocalDate, Long> daily = new java.util.LinkedHashMap<>();
        for (TimerInterval interval : updatedIntervals) {
            newDuration += Math.max(0L, Duration.between(interval.start(), interval.end()).getSeconds());
            TimerDailySeconds.addInterval(daily, interval.start(), interval.end());
        }
        if (newDuration == 0L) {
            newDuration = 1L;
            daily.merge(startedAt.toLocalDate(), 1L, Long::sum);
        }
        session.setStartedAt(startedAt);
        session.setEndedAt(endedAt);
        session.setDurationSeconds(newDuration);
        session.setDailySeconds(daily);
        session.setTimerIntervals(updatedIntervals);
        task.setTotalTimeSpentSeconds(Math.max(0L, task.getTotalTimeSpentSeconds() - oldDuration + newDuration));
        timeLogs.save(session);
        repository.save(task);
    }

    private List<TimerInterval> adjustSessionIntervals(List<TimerInterval> existing, LocalDateTime startedAt, LocalDateTime endedAt) {
        if (existing == null || existing.size() <= 1) {
            return List.of(new TimerInterval(startedAt, endedAt));
        }
        List<TimerInterval> adjusted = existing.stream()
                .filter(interval -> !interval.end().isBefore(startedAt) && !interval.start().isAfter(endedAt))
                .map(interval -> new TimerInterval(
                        interval.start().isBefore(startedAt) ? startedAt : interval.start(),
                        interval.end().isAfter(endedAt) ? endedAt : interval.end()))
                .filter(interval -> !interval.end().isBefore(interval.start()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        if (adjusted.isEmpty()) {
            return List.of(new TimerInterval(startedAt, endedAt));
        }
        TimerInterval first = adjusted.get(0);
        if (startedAt.isBefore(first.start())) {
            adjusted.set(0, new TimerInterval(startedAt, first.end()));
        }
        int lastIdx = adjusted.size() - 1;
        TimerInterval last = adjusted.get(lastIdx);
        if (endedAt.isAfter(last.end())) {
            adjusted.set(lastIdx, new TimerInterval(last.start(), endedAt));
        }
        return List.copyOf(adjusted);
    }

    @Transactional
    public LocalDateTime updateIterationCompletionNote(Long taskId, int iterationNumber, String completionNote) {
        Task task = requireIterationTarget(taskId, iterationNumber);
        String normalized = completionNote == null || completionNote.isBlank() ? null : completionNote.trim();
        if (normalized != null && normalized.length() > 2000) {
            throw new IllegalArgumentException("Completion note must be 2,000 characters or fewer.");
        }
        if (iterationNumber == task.getIteration()) {
            if (task.getStatus() != TaskStatus.COMPLETED) {
                throw new IllegalArgumentException("Complete this iteration before adding a completion note.");
            }
            syncCompletedIterationAndActivityNote(task, normalized);
            return task.getCompletedAt();
        }
        TaskIteration iteration = findOrCreateIteration(task, iterationNumber);
        iteration.setCompletionNote(normalized);
        taskIterations.save(iteration);
        if (activityRepository != null) {
            Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
            LocalDateTime completedAt = iteration.getCompletedAt();
            for (TaskActivity event : activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId)) {
                if (event.getAction() == TaskActivity.Action.COMPLETED
                        && ((completedAt != null && completedAt.equals(event.getOccurredAt()))
                        || (completedAt == null && resolveIterationForTimestamp(event.getOccurredAt(), starts) == iterationNumber))) {
                    event.setNote(normalized);
                    activityRepository.save(event);
                    break;
                }
            }
        }
        return iteration.getCompletedAt();
    }

    @Transactional
    public void syncCompletionNoteFromTimeline(Long taskId, LocalDateTime occurredAt, String completionNote) {
        if (taskId == null || occurredAt == null) return;
        Task task = getForUpdate(taskId);
        String normalized = completionNote == null || completionNote.isBlank() ? null : completionNote.trim();
        if (normalized != null && normalized.length() > 2000) {
            throw new IllegalArgumentException("Completion note must be 2,000 characters or fewer.");
        }
        if (task.getStatus() == TaskStatus.COMPLETED && occurredAt.equals(task.getCompletedAt())) {
            syncCompletedIterationAndActivityNote(task, normalized);
            return;
        }
        if (taskIterations != null) {
            for (TaskIteration iteration : taskIterations.findByTaskIdOrderByIterationNumberAsc(taskId)) {
                if (occurredAt.equals(iteration.getCompletedAt())) {
                    iteration.setCompletionNote(normalized);
                    taskIterations.save(iteration);
                    break;
                }
            }
        }
        if (activityRepository != null) {
            for (TaskActivity event : activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId)) {
                if (event.getAction() == TaskActivity.Action.COMPLETED && occurredAt.equals(event.getOccurredAt())) {
                    event.setNote(normalized);
                    activityRepository.save(event);
                    break;
                }
            }
        }
    }

    @Transactional
    public void updateIterationTaskNotes(Long taskId, int iterationNumber, String taskNotes) {
        Task task = requireIterationTarget(taskId, iterationNumber);
        String normalized = taskNotes == null || taskNotes.isBlank() ? null : taskNotes.trim();
        if (normalized != null && normalized.length() > Task.MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("Notes must be " + Task.MAX_DESCRIPTION_LENGTH + " characters or fewer.");
        }
        if (iterationNumber == task.getIteration()) {
            task.setDescription(normalized == null ? "" : normalized);
            repository.save(task);
            return;
        }
        TaskIteration iteration = findOrCreateIteration(task, iterationNumber);
        iteration.setTaskNotes(normalized);
        taskIterations.save(iteration);
    }

    @Transactional(readOnly = true)
    public Map<Integer, LocalDateTime> iterationStartMap(Long taskId) {
        return buildIterationStartMap(get(taskId));
    }

    @Transactional(readOnly = true)
    public Map<Integer, LocalDateTime> attachmentIterationStartMap(Long taskId) {
        return buildAttachmentIterationStartMap(get(taskId));
    }

    @Transactional
    public int deleteIteration(Long taskId, int iterationNumber) {
        Task task = requireIterationTarget(taskId, iterationNumber);
        int current = task.getIteration();
        if (current <= 1) {
            throw new IllegalArgumentException("Cannot delete the only iteration of a task. Move the task to Trash instead.");
        }
        Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
        boolean deletingCurrent = iterationNumber == current;
        if (deletingCurrent && task.getTimerStatus() != TaskTimerStatus.STOPPED) {
            stopTimer(task, null);
        }

        if (timeLogs != null) {
            long removedSeconds = 0L;
            List<TaskTimeLog> removedLogs = new ArrayList<>();
            for (TaskTimeLog log : timeLogs.findByTaskIdOrderByStartedAtDesc(taskId)) {
                if (resolveIterationForTimestamp(log.getStartedAt(), starts) == iterationNumber) {
                    removedLogs.add(log);
                    removedSeconds += log.getDurationSeconds();
                }
            }
            if (!removedLogs.isEmpty()) {
                timeLogs.deleteAll(removedLogs);
                task.setTotalTimeSpentSeconds(Math.max(0L, task.getTotalTimeSpentSeconds() - removedSeconds));
            }
        }

        List<TaskIteration> stored = iterationsForTask(taskId);
        LocalDateTime nextFirstStart = iterationNumber == 1 ? starts.get(2) : null;
        if (activityRepository != null) {
            List<TaskActivity> allEvents = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId);
            List<TaskActivity> removedEvents = new ArrayList<>();
            boolean hasPromotedCreated = false;
            Long promotedProgressUpdateId = null;
            for (TaskActivity event : allEvents) {
                if (event.getAction() == TaskActivity.Action.DELETED) {
                    continue;
                }
                int eventIter = resolveActivityIteration(event, starts, stored);
                if (eventIter == iterationNumber) {
                    removedEvents.add(event);
                } else if (iterationNumber == 1 && eventIter == 2 && nextFirstStart != null
                        && event.getAction() == TaskActivity.Action.STATUS_CHANGED
                        && event.getStatus() == TaskStatus.YET_TO_START
                        && nextFirstStart.equals(event.getOccurredAt())) {
                    if (promotedProgressUpdateId == null && event.getProgressUpdateId() != null) {
                        promotedProgressUpdateId = event.getProgressUpdateId();
                    }
                    removedEvents.add(event);
                } else if (iterationNumber == 1 && event.getAction() == TaskActivity.Action.CREATED) {
                    hasPromotedCreated = true;
                }
            }
            if (!removedEvents.isEmpty()) {
                activityRepository.deleteAll(removedEvents);
            }
            if (iterationNumber == 1 && nextFirstStart != null && task.getCreatedAt() != null) {
                repository.correctCreatedAt(taskId, task.getCreatedAt(), nextFirstStart);
            }
            if (iterationNumber == 1 && nextFirstStart != null && !hasPromotedCreated) {
                var category = task.getCategory();
                TaskActivity promotedCreated = new TaskActivity(
                        task.getId(),
                        task.getName(),
                        category.getId(),
                        category.getName(),
                        category.getColor(),
                        TaskActivity.Action.CREATED,
                        null,
                        null,
                        nextFirstStart,
                        null);
                promotedCreated.setProgressUpdateId(promotedProgressUpdateId);
                activityRepository.save(promotedCreated);
            }
        }

        TaskIteration targetRecord = null;
        TaskIteration previousRecord = null;
        List<TaskIteration> shifted = new ArrayList<>();
        for (TaskIteration item : stored) {
            int num = item.getIterationNumber();
            if (num == iterationNumber) {
                targetRecord = item;
            } else if (num > iterationNumber) {
                item.setIterationNumber(num - 1);
                shifted.add(item);
            } else if (deletingCurrent && num == iterationNumber - 1) {
                previousRecord = item;
            }
        }
        if (targetRecord != null) {
            taskIterations.delete(targetRecord);
        }
        if (!shifted.isEmpty()) {
            taskIterations.saveAll(shifted);
        }

        boolean postgres = isPostgresDatabase();
        if (postgres) {
            setTaskActivitySuppressed(true);
        }
        try {
            if (deletingCurrent) {
                task.setDescription(previousRecord != null ? previousRecord.getTaskNotes() : null);
                task.setCompletionNote(previousRecord != null ? previousRecord.getCompletionNote() : null);
                LocalDateTime prevCompletedAt = previousRecord != null ? previousRecord.getCompletedAt() : null;
                task.setCompletedAt(prevCompletedAt);
                task.setStatus(prevCompletedAt != null ? TaskStatus.COMPLETED : TaskStatus.YET_TO_START);
                if (previousRecord != null && previousRecord.getPlannedDate() != null) {
                    task.setPlannedDate(previousRecord.getPlannedDate());
                    task.setDeadline(previousRecord.getDeadline());
                }
                if (task.getStatus() == TaskStatus.COMPLETED) {
                    task.setBoardPosition(null);
                }
            }
            task.setIteration(current - 1);
            repository.save(task);
            repository.flush();
        } finally {
            if (postgres) {
                setTaskActivitySuppressed(false);
            }
        }
        return task.getIteration();
    }

    private Map<Integer, LocalDateTime> buildAttachmentIterationStartMap(Task task) {
        Map<Integer, LocalDateTime> starts = new java.util.LinkedHashMap<>();
        if (task.getIteration() <= 1 || taskIterations == null) {
            return starts;
        }
        List<TaskIteration> stored = taskIterations.findByTaskIdOrderByIterationNumberAsc(task.getId());
        Map<Integer, TaskIteration> byNumber = new java.util.LinkedHashMap<>();
        for (TaskIteration item : stored) {
            byNumber.put(item.getIterationNumber(), item);
            if (item.getIterationNumber() > 1) {
                // Uploads are dated by when they were saved, including when an iteration was backdated.
                LocalDateTime start = item.getCreatedAt() != null
                        ? item.getCreatedAt()
                        : item.getStartedAt();
                if (start != null) {
                    starts.put(item.getIterationNumber(), start);
                }
            }
        }
        for (int iter = 2; iter <= task.getIteration(); iter++) {
            if (!starts.containsKey(iter)) {
                TaskIteration prev = byNumber.get(iter - 1);
                if (prev != null && prev.getCompletedAt() != null) {
                    starts.put(iter, prev.getCompletedAt().plusNanos(1));
                }
            }
        }
        return starts;
    }

    private Map<Integer, LocalDateTime> buildIterationStartMap(Task task) {
        return buildIterationStartMap(task, iterationsForTask(task.getId()));
    }

    private Map<Integer, LocalDateTime> buildIterationStartMap(Task task, List<TaskIteration> iterations) {
        Map<Integer, LocalDateTime> starts = new java.util.LinkedHashMap<>();
        iterations.stream().filter(item -> item.getStartedAt() != null)
                .forEach(item -> starts.put(item.getIterationNumber(), item.getStartedAt()));
        if (!starts.containsKey(1) && task.getCreatedAt() != null) {
            starts.put(1, task.getCreatedAt());
        }
        for (int iter = 2; iter <= task.getIteration(); iter++) {
            if (!starts.containsKey(iter)) {
                int previousIteration = iter - 1;
                TaskIteration prev = iterations.stream()
                        .filter(item -> item.getIterationNumber() == previousIteration)
                        .findFirst().orElse(null);
                if (prev != null && prev.getCompletedAt() != null) {
                    starts.put(iter, prev.getCompletedAt().plusNanos(1));
                }
            }
        }
        return starts;
    }

    public int activityIteration(Task task, TaskActivity activity) {
        if (task.getIteration() <= 1) return 1;
        return resolveActivityIteration(activity, buildIterationStartMap(task), iterationsForTask(task.getId()));
    }

    private int resolveActivityIteration(TaskActivity activity, Map<Integer, LocalDateTime> starts,
                                         List<TaskIteration> iterations) {
        LocalDateTime time = activity.getSessionStartedAt() != null
                ? activity.getSessionStartedAt() : activity.getOccurredAt();
        int resolved = resolveIterationForTimestamp(time, starts);
        if (activity.getAction() != TaskActivity.Action.COMPLETED) return resolved;

        int matching = resolved;
        for (TaskIteration iteration : iterations) {
            if (time.equals(iteration.getCompletedAt())) {
                if (iteration.getIterationNumber() == resolved) return resolved;
                matching = iteration.getIterationNumber();
            }
        }
        return matching;
    }

    private int resolveIterationForTimestamp(LocalDateTime time, Map<Integer, LocalDateTime> starts) {
        if (time == null || starts == null || starts.isEmpty()) {
            return 1;
        }
        return starts.entrySet().stream()
                .filter(entry -> !time.isBefore(entry.getValue()))
                .mapToInt(Map.Entry::getKey)
                .max().orElse(1);
    }

    private Task requireIterationTarget(Long taskId, int iterationNumber) {
        if (taskIterations == null) {
            throw new ResourceNotFoundException("Iteration not found");
        }
        Task task = getForUpdate(taskId);
        if (iterationNumber < 1 || iterationNumber > task.getIteration()) {
            throw new ResourceNotFoundException("Iteration not found");
        }
        return task;
    }

    private TaskIteration findOrCreateIteration(Task task, int iterationNumber) {
        return taskIterations.findByTaskIdAndIterationNumber(task.getId(), iterationNumber)
                .orElseGet(() -> {
                    TaskIteration iter = new TaskIteration();
                    iter.setTask(task);
                    iter.setIterationNumber(iterationNumber);
                    iter.setStartedAt(task.getCreatedAt() != null ? task.getCreatedAt() : LocalDateTime.now());
                    return iter;
                });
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
        return repository.findByTimerStatus(TaskTimerStatus.RUNNING).stream()
                .filter(task -> !task.isArchived())
                .toList();
    }

    public List<Task> getOpenTimers() {
        return repository.findByTimerStatusInAndArchivedFalse(
                        List.of(TaskTimerStatus.RUNNING, TaskTimerStatus.PAUSED)).stream()
                .sorted(java.util.Comparator
                        .comparing((Task task) -> task.getTimerStatus() != TaskTimerStatus.RUNNING)
                        .thenComparing(Task::getId, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
    }

    public List<Task> findOpenTimerTasks(String query, Long categoryId) {
        return repository.findOpenTimerTasks(normalizeQuery(query), categoryId, TaskTimerStatus.STOPPED);
    }

    public Optional<Task> getActiveTimer() {
        return getActiveTimers().stream().findFirst();
    }

    private long latestActivityId(Long taskId) {
        if (activityRepository == null || taskId == null) return 0L;
        return activityRepository.findFirstByTaskIdOrderByIdDesc(taskId)
                .map(TaskActivity::getId)
                .orElse(0L);
    }

    private TaskActivity syncOrRecordActivity(Task task, long previousActivityId,
                                              TaskActivity.Action action, TaskStatus status,
                                              TaskStatus previousStatus, LocalDateTime occurredAt, String note) {
        if (activityRepository == null || task == null || task.getId() == null) return null;
        LocalDateTime eventTime = occurredAt != null ? occurredAt : LocalDateTime.now();
        List<TaskActivity> existing = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId());
        for (TaskActivity event : existing) {
            boolean createdDuringFlush = event.getId() != null && event.getId() > previousActivityId;
            boolean sameNewTaskCreation = action == TaskActivity.Action.CREATED
                    && event.getAction() == TaskActivity.Action.CREATED
                    && event.getOccurredAt() != null
                    && Math.abs(Duration.between(event.getOccurredAt(), eventTime).toSeconds()) <= 3;
            if ((createdDuringFlush || sameNewTaskCreation)
                    && event.getAction() == action
                    && (action == TaskActivity.Action.CREATED || event.getStatus() == status)) {
                if (note != null && !note.isBlank() && (event.getNote() == null || event.getNote().isBlank())) {
                    event.setNote(note.trim());
                    return activityRepository.save(event);
                }
                return event;
            }
        }
        return insertActivity(task, action, status, previousStatus, eventTime, note);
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
        insertActivity(task, action, status, previousStatus, eventTime, note);
    }

    private TaskActivity insertActivity(Task task, TaskActivity.Action action, TaskStatus status,
                                        TaskStatus previousStatus, LocalDateTime eventTime, String note) {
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
        return activityRepository.save(act);
    }

    private void synchronizeCompletion(Task task, TaskStatus status) {
        synchronizeCompletion(task, status, null);
    }

    private void synchronizeCompletion(Task task, TaskStatus status, LocalDateTime occurredAt) {
        if (status == TaskStatus.COMPLETED) {
            if (occurredAt != null) {
                task.setCompletedAt(occurredAt);
            } else if (task.getCompletedAt() == null) {
                task.setCompletedAt(LocalDateTime.now());
            }
        }
        if (status != TaskStatus.COMPLETED) task.setCompletedAt(null);
    }

    private String normalizeQuery(String value) { return value == null ? "" : value.trim(); }
}
