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
                ? repository.findForBoardWithRollover(today,
                        today.atStartOfDay(), today.plusDays(1).atStartOfDay())
                : forDate(date);
        return boardTasks.stream()
                .sorted(Comparator.comparing(task -> boardPositionOn(task, date), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    private static Integer boardPositionOn(Task task, LocalDate date) {
        LocalDate rankedOn = task.getBoardPositionDate();
        return rankedOn == null || rankedOn.equals(date) ? task.getBoardPosition() : null;
    }

    public static Comparator<Task> categoryBoardOrder(LocalDate date) {
        return Comparator.comparing((Task task) -> date.equals(task.getCategoryBoardPositionDate())
                        ? task.getCategoryBoardPosition() : null, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(task -> boardPositionOn(task, date), Comparator.nullsLast(Comparator.naturalOrder()));
    }

    public List<Task> forBoard(LocalDate date, java.time.LocalTime asOf) {
        if (asOf == null || date == null || !date.isBefore(LocalDate.now())) return forBoard(date);
        return boardHistory(date, date, asOf, null).get(date);
    }

    public List<Task> forHistoricalBoardCategory(LocalDate date, java.time.LocalTime asOf, Long categoryId) {
        return boardHistory(date, date, asOf, categoryId).get(date);
    }

    public Map<LocalDate, List<Task>> boardHistory(LocalDate start, LocalDate end) {
        return boardHistory(start, end, null, null);
    }

    private Map<LocalDate, List<Task>> boardHistory(LocalDate start, LocalDate end, java.time.LocalTime asOf, Long categoryId) {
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
        for (Task archived : repository.findTasksArchivedAfterBoardStart(start.atStartOfDay(), end, end.plusDays(1).atStartOfDay())) {
            if (seenIds.add(archived.getId())) candidates.add(archived);
        }
        if (activityRepository != null) {
            for (Task historical : repository.findTasksHistoricallyPlanned(start.atStartOfDay(), end, end.plusDays(1).atStartOfDay())) {
                if (seenIds.add(historical.getId())) candidates.add(historical);
            }
        }
        Map<Long, List<TaskActivity>> boardDetails = activityRepository == null || seenIds.isEmpty() ? Map.of()
                : activityRepository.findByTaskIdInAndBoardEffectiveAtIsNotNullOrderByBoardEffectiveAtAscIdAsc(seenIds)
                        .stream().collect(Collectors.groupingBy(TaskActivity::getTaskId));
        if (categoryId != null) {
            candidates.removeIf(task -> (task.getCategory() == null || !categoryId.equals(task.getCategory().getId()))
                    && boardDetails.getOrDefault(task.getId(), List.of()).stream()
                            .noneMatch(details -> categoryId.equals(details.getCategoryId())));
            seenIds.retainAll(candidates.stream().map(Task::getId).collect(Collectors.toSet()));
        }
        Map<Long, List<TaskIteration>> iterationsByTask = Map.of();
        if (taskIterations != null && !seenIds.isEmpty()) {
            iterationsByTask = taskIterations.findByTaskIdInOrderByIterationNumberAsc(seenIds).stream()
                    .collect(Collectors.groupingBy(item -> item.getTask().getId()));
        }
        Map<Long, List<TaskTimeLog>> logsByTask = timeLogs == null || seenIds.isEmpty() ? Map.of()
                : timeLogs.findByTaskIdInOrderByStartedAtDesc(seenIds).stream()
                        .collect(Collectors.groupingBy(log -> log.getTask().getId()));
        Map<Long, List<TaskActivity>> events = activityRepository == null || seenIds.isEmpty() ? Map.of()
                : activityRepository.findByTaskIdInAndActionInAndOccurredAtGreaterThanEqualOrderByOccurredAtAscIdAsc(
                        seenIds, List.of(TaskActivity.Action.STATUS_CHANGED, TaskActivity.Action.COMPLETED), start.atStartOfDay())
                .stream().collect(Collectors.groupingBy(TaskActivity::getTaskId));
        Map<Long, List<TaskActivity>> visibilityEvents = activityRepository == null || seenIds.isEmpty() ? Map.of()
                : activityRepository.findByTaskIdInAndActionInOrderByOccurredAtAscIdAsc(
                        seenIds, List.of(TaskActivity.Action.ARCHIVED, TaskActivity.Action.UNARCHIVED,
                                TaskActivity.Action.ROLLOVER_STOPPED, TaskActivity.Action.ROLLOVER_RESUMED))
                        .stream().collect(Collectors.groupingBy(TaskActivity::getTaskId));
        LocalDate today = LocalDate.now();
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            if (!date.isBefore(today)) {
                days.put(date, forBoard(date));
                continue;
            }
            LocalDateTime snapshotAt = date.atTime(asOf != null ? asOf : java.time.LocalTime.MAX);
            List<Task> day = new ArrayList<>();
            for (Task task : candidates) {
                List<TaskActivity> visibility = visibilityEvents.getOrDefault(task.getId(), List.of());
                if (wasArchivedAt(task, visibility, snapshotAt)) continue;
                List<TaskActivity> metadata = boardDetails.getOrDefault(task.getId(), List.of());
                TaskActivity details = null;
                for (TaskActivity item : metadata) {
                    if (item.getBoardEffectiveAt().isAfter(snapshotAt)) break;
                    details = item;
                }
                if (details == null && !metadata.isEmpty()
                        && metadata.get(0).getAction() == TaskActivity.Action.CREATED) continue;
                if (categoryId != null && details != null && !categoryId.equals(details.getCategoryId())) continue;
                List<TaskIteration> taskIters = iterationsByTask.getOrDefault(task.getId(), List.of());
                TaskIteration historicalIter = resolveHistoricalBoardIteration(task, taskIters, snapshotAt);
                LocalDate effectivePlannedDate = historicalIter != null
                        ? (historicalIter.getPlannedDate() != null ? historicalIter.getPlannedDate() : historicalIter.getStartedAt().toLocalDate())
                        : details != null ? details.getBoardPlannedDate() : task.getPlannedDate();
                if (effectivePlannedDate == null || effectivePlannedDate.isAfter(date)) continue;

                LocalDateTime effectiveCompletedAt = historicalIter != null ? historicalIter.getCompletedAt() : task.getCompletedAt();
                TaskStatus status = historicalIter != null
                        ? (effectiveCompletedAt != null ? TaskStatus.COMPLETED : task.getStatus())
                        : task.getStatus();
                boolean closedOnDate = effectiveCompletedAt != null && effectiveCompletedAt.toLocalDate().equals(date)
                        && !effectiveCompletedAt.isAfter(snapshotAt);
                List<TaskActivity> taskEvents = events.getOrDefault(task.getId(), List.of());
                for (TaskActivity event : taskEvents) {
                    LocalDate eventDate = event.getOccurredAt().toLocalDate();
                    if (event.getOccurredAt().isAfter(snapshotAt)) {
                        if (event.getPreviousStatus() != null) status = event.getPreviousStatus();
                        break;
                    }
                    if (event.getStatus() != null) status = event.getStatus();
                    if (eventDate.equals(date)) closedOnDate = true;
                }
                if (status == TaskStatus.COMPLETED && effectiveCompletedAt != null
                        && effectiveCompletedAt.isAfter(snapshotAt)
                        && taskEvents.isEmpty()) status = TaskStatus.YET_TO_START;
                if (effectivePlannedDate.equals(date) || closedOnDate
                        || (status != TaskStatus.COMPLETED && status != TaskStatus.BLOCKED && !rolloverStoppedAt(visibility, snapshotAt))) {
                    Task snapshot = new Task();
                    BeanUtils.copyProperties(task, snapshot);
                    snapshot.setStatus(status);
                    if (details != null) {
                        applyBoardDetails(snapshot, details);
                    }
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
                    snapshot.setTotalTimeSpentSeconds(historicalBoardSeconds(snapshot.getIteration(), task.getIteration(), snapshotAt, taskIters,
                            logsByTask.getOrDefault(task.getId(), List.of())));
                    day.add(snapshot);
                }
            }
            LocalDate boardDay = date;
            day.sort(Comparator.comparing(task -> boardPositionOn(task, boardDay), Comparator.nullsLast(Comparator.naturalOrder())));
            days.put(date, day);
        }
        return days;
    }

    private void applyBoardDetails(Task snapshot, TaskActivity details) {
        snapshot.setName(details.getTaskName());
        snapshot.setPlannedDate(details.getBoardPlannedDate());
        snapshot.setDeadline(details.getBoardDeadline());
        if (details.getBoardPriority() != null) snapshot.setPriority(Priority.valueOf(details.getBoardPriority()));
        var category = new com.productivity.category.entity.Category();
        category.setId(details.getCategoryId());
        category.setName(details.getCategoryName());
        category.setColor(details.getCategoryColor());
        if (snapshot.getCategory() != null) category.setIcon(snapshot.getCategory().getIcon());
        snapshot.setCategory(category);
    }

    private boolean wasArchivedAt(Task task, List<TaskActivity> events, LocalDateTime snapshotAt) {
        var archiveEvents = events.stream().filter(event -> event.getAction() == TaskActivity.Action.ARCHIVED
                || event.getAction() == TaskActivity.Action.UNARCHIVED).toList();
        if (archiveEvents.isEmpty()) {
            return task.isArchived() && (task.getArchivedAt() == null || !task.getArchivedAt().isAfter(snapshotAt));
        }
        boolean archived = archiveEvents.get(0).getAction() == TaskActivity.Action.UNARCHIVED;
        for (TaskActivity event : archiveEvents) {
            if (event.getOccurredAt().isAfter(snapshotAt)) break;
            archived = event.getAction() == TaskActivity.Action.ARCHIVED;
        }
        return archived;
    }

    private long historicalBoardSeconds(int iteration, int currentIteration, LocalDateTime cutoff, List<TaskIteration> iterations,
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
        return logs.stream()
                .filter(log -> log.getStartedAt().isBefore(cutoff))
                .filter(log -> workSessionIteration(log, starts) == iteration)
                .mapToLong(log -> log.secondsThrough(cutoff)).sum();
    }

    private TaskIteration resolveHistoricalBoardIteration(Task task, List<TaskIteration> taskIters, LocalDateTime snapshotAt) {
        if (taskIters == null || taskIters.isEmpty() || task.getIteration() <= 1) {
            return null;
        }
        TaskIteration matched = null;
        for (TaskIteration iter : taskIters) {
            LocalDateTime start = iter.getIterationNumber() > 1 && iter.getStartedAt() != null
                    ? iter.getStartedAt() : iter.getPlannedDate() != null ? iter.getPlannedDate().atStartOfDay() : null;
            if (start != null && !start.isAfter(snapshotAt)) {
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
        return placeOnBoard(id, date, status, before, after, completionTransition, completionNote, occurredAt, null);
    }

    @Transactional
    public TaskActivity placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after,
                                     CompletionTransition completionTransition, String completionNote,
                                     LocalDateTime occurredAt, java.time.LocalTime boardAsOf) {
        return placeOnBoard(id, date, status, before, after, completionTransition, completionNote, occurredAt, boardAsOf, null);
    }

    @Transactional
    public TaskActivity placeOnBoard(Long id, LocalDate date, TaskStatus status, Long before, Long after,
                                     CompletionTransition completionTransition, String completionNote,
                                     LocalDateTime occurredAt, java.time.LocalTime boardAsOf, Long boardCategory) {
        boolean pastBoard = date.isBefore(LocalDate.now());
        if (pastBoard && (before != null || after != null)) {
            throw new BoardMoveRejectedException("Cards cannot be reordered on a past board.");
        }
        Task moved = lockForBoardEdit(id, date, status, boardCategory);
        if (!pastBoard && !inBoardCategory(moved, boardCategory)) {
            throw new BoardMoveRejectedException("This task changed categories. Refresh the board and try again.");
        }
        if (moved.isArchived()) throw new BoardMoveRejectedException("Unarchive the task before changing its status.");
        long previousActivityId = latestActivityId(id);
        if (pastBoard) {
            Task historical = forBoard(date, boardAsOf).stream().filter(task -> task.getId().equals(id))
                    .findFirst().orElseThrow(() -> new ResourceNotFoundException("Task is no longer on this board"));
            if (completionTransition != null) {
                return undoOrReworkBoardStatus(moved, historical, date, status, completionTransition, occurredAt);
            }
            if (historical.getStatus().isBackwardBoardMoveTo(status)) {
                throw new BoardMoveRejectedException("Choose Undo or Rework for a backward move on a past board.");
            }
            if (historical.getStatus() == status) return null;
            if (occurredAt == null || !occurredAt.toLocalDate().equals(date)) {
                throw new BoardMoveRejectedException("Choose a time on the selected board date.");
            }
            TaskActivity next = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(id).stream()
                    .filter(event -> event.getOccurredAt().isAfter(occurredAt)
                            && (event.getAction() == TaskActivity.Action.STATUS_CHANGED
                                || event.getAction() == TaskActivity.Action.COMPLETED))
                    .reduce((latest, earlier) -> earlier).orElse(null);
            if (next != null) {
                TaskStatus previous = next.getPreviousStatus() != null ? next.getPreviousStatus() : historical.getStatus();
                next.setPreviousStatus(status);
                return insertActivity(moved, status == TaskStatus.COMPLETED ? TaskActivity.Action.COMPLETED
                        : TaskActivity.Action.STATUS_CHANGED, status, previous, occurredAt, completionNote);
            }
            if (moved.getStatus() == TaskStatus.COMPLETED) {
                throw new BoardMoveRejectedException("Use Undo or Rework to change a completed task.");
            }
            if (moved.getTimerStatus() != TaskTimerStatus.STOPPED && status != TaskStatus.IN_PROGRESS) {
                throw new BoardMoveRejectedException("Stop the live timer before changing this task’s past status.");
            }
            return changeStatus(moved, status, completionNote, previousActivityId, occurredAt);
        }
        if (completionTransition == null && moved.getStatus() == TaskStatus.COMPLETED
                && moved.getStatus().isBackwardBoardMoveTo(status)) {
            throw new BoardMoveRejectedException("Choose Undo or Rework to move this task backward.");
        }
        if (completionTransition != null) {
            boolean eligible = completionTransition == CompletionTransition.REOPEN
                    ? moved.getStatus() == TaskStatus.COMPLETED && status != TaskStatus.COMPLETED
                    : moved.getStatus().isBackwardBoardMoveTo(status);
            if (!eligible) {
                throw new BoardMoveRejectedException("This task is no longer eligible for that completion change. Refresh the board and try again.");
            }
        }
        List<Task> boardTasks = categoryBoardTasks(date, boardCategory);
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
            if (!date.equals(LocalDate.now()) || boardRollbackTargets(moved).contains(status)) {
                rollBackStatus(moved, status, previousActivityId);
            } else if (moved.getStatus() == TaskStatus.COMPLETED) {
                LocalDateTime cutoff = occurredAt != null ? occurredAt : date.atTime(LocalDateTime.now().toLocalTime());
                statusActivity = undoOrReworkBoardStatus(moved, moved, date, status, completionTransition, cutoff);
            } else {
                statusActivity = changeStatus(moved, status, completionNote, previousActivityId, occurredAt);
            }
        } else if (moved.getStatus() != status) {
            statusActivity = changeStatus(moved, status, completionNote, previousActivityId, occurredAt);
        }
        destination.add(position, moved);
        for (int i = 0; i < destination.size(); i++) {
            Task ordered = destination.get(i);
            if (entityManager != null && !entityManager.contains(ordered)) ordered = repository.getReferenceById(ordered.getId());
            if (boardCategory == null) {
                ordered.setBoardPosition(i);
                ordered.setBoardPositionDate(date);
            } else {
                ordered.setCategoryBoardPosition(i, date);
            }
        }
        return statusActivity;
    }

    @Transactional
    public Task lockForBoardEdit(Long id, LocalDate date, TaskStatus destination, Long boardCategory) {
        if (!date.isBefore(LocalDate.now())) {
            Set<Long> lockIds = new TreeSet<>();
            lockIds.add(id);
            for (Task task : categoryBoardTasks(date, boardCategory)) {
                if (task.getStatus().getBoardColumn() == destination.getBoardColumn()
                        || task.getStatus().getBoardColumn() == TaskStatus.YET_TO_START) {
                    lockIds.add(task.getId());
                }
            }
            repository.findAllByIdForUpdate(lockIds);
        }
        return getForUpdate(id);
    }

    private List<Task> categoryBoardTasks(LocalDate date, Long category) {
        List<Task> cards = forBoard(date);
        if (category == null) return cards;
        return cards.stream().filter(task -> inBoardCategory(task, category))
                .sorted(categoryBoardOrder(date)).toList();
    }

    private boolean inBoardCategory(Task task, Long category) {
        return category == null || (task.getCategory() != null && category.equals(task.getCategory().getId()));
    }

    private TaskActivity undoOrReworkBoardStatus(Task task, Task historical, LocalDate date, TaskStatus status,
                                            CompletionTransition transition, LocalDateTime cutoff) {
        if (cutoff == null || !cutoff.toLocalDate().equals(date)
                || !historical.getStatus().isBackwardBoardMoveTo(status)) {
            throw new BoardMoveRejectedException("Choose a backward move and a time on the selected board date.");
        }
        List<TaskIteration> iterations = iterationsForTask(task.getId());
        if (historical.getIteration() != task.getIteration()
                || iterations.stream().anyMatch(iteration -> iteration.getIterationNumber() > 1
                        && iteration.getStartedAt().isAfter(cutoff))) {
            throw new BoardMoveRejectedException("Choose a time within the task's current iteration.");
        }
        if (task.getTimerStatus() != TaskTimerStatus.STOPPED) {
            throw new BoardMoveRejectedException("Stop the task timer before changing its past status.");
        }

        List<TaskActivity> statusChanges = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(task.getId())
                .stream().filter(event -> event.getAction() == TaskActivity.Action.STATUS_CHANGED
                        || event.getAction() == TaskActivity.Action.COMPLETED)
                .toList();
        List<TaskActivity> laterChanges = statusChanges.stream()
                .filter(event -> event.getOccurredAt().isAfter(cutoff)).toList();
        TaskStatus statusAtCutoff = laterChanges.isEmpty() ? task.getStatus()
                : laterChanges.get(laterChanges.size() - 1).getPreviousStatus();
        boolean rework = transition == CompletionTransition.REOPEN;
        if (!rework && historical.getStatus() == TaskStatus.COMPLETED && statusAtCutoff == TaskStatus.COMPLETED) {
            TaskActivity completion = statusChanges.stream()
                    .filter(event -> !event.getOccurredAt().isAfter(cutoff))
                    .findFirst().orElse(null);
            if (completion != null && completion.getAction() == TaskActivity.Action.COMPLETED
                    && completion.getOccurredAt().toLocalDate().equals(date)) {
                statusAtCutoff = completion.getPreviousStatus() != null ? completion.getPreviousStatus() : status;
                activityRepository.delete(completion);
            }
        }
        if (statusAtCutoff == null) {
            statusAtCutoff = historical.getStatus();
        }
        activityRepository.deleteAll(laterChanges);
        if (!rework) {
            task.setStatus(status);
        }
        if (!rework || (task.getCompletedAt() != null && task.getCompletedAt().isAfter(cutoff))) {
            task.setCompletedAt(null);
            task.setCompletionNote(null);
            iterations.stream().filter(iteration -> iteration.getIterationNumber() == task.getIteration())
                    .forEach(iteration -> {
                        iteration.setCompletedAt(null);
                        iteration.setCompletionNote(null);
                    });
        }
        if (rework) {
            task.setStatus(statusAtCutoff);
            LocalDate previousPlannedDate = task.getPlannedDate();
            LocalDate previousDeadline = task.getDeadline();
            task.setPlannedDate(date);
            if (previousDeadline != null && previousDeadline.isBefore(date)) {
                task.setDeadline(null);
            }
            beginNewIteration(task, cutoff, previousPlannedDate, previousDeadline);
        }
        task.setBoardPosition(null);
        flushWithoutTaskActivity();
        TaskActivity result = insertActivity(task, TaskActivity.Action.STATUS_CHANGED, task.getStatus(), statusAtCutoff, cutoff, null);
        if (rework) setBoardDetails(result, task, cutoff);
        return result;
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
        return saveWithBoardTime(task, null);
    }

    private Task saveWithBoardTime(Task task, LocalDateTime boardTime) {
        boolean isNew = task.getId() == null;
        validateDates(task);
        boolean startImmediately = isNew && task.getStatus() == TaskStatus.IN_PROGRESS;
        if (startImmediately) {
            task.setStatus(TaskStatus.YET_TO_START);
        }
        synchronizeCompletion(task, task.getStatus());
        Task saved = repository.save(task);
        if (isNew) {
            if (saved.getStatus() == TaskStatus.COMPLETED) {
                recordIterationCompletion(saved, saved.getIteration(), saved.getCompletedAt(), saved.getCompletionNote());
            }
            repository.flush();
            LocalDateTime createdAt = saved.getCreatedAt() != null ? saved.getCreatedAt() : LocalDateTime.now();
            TaskActivity created = syncOrRecordActivity(saved, 0L, TaskActivity.Action.CREATED, saved.getStatus(), null,
                    createdAt, null);
            if (created != null) {
                setBoardDetails(created, saved, boardTime != null ? boardTime : effectiveBoardStart(saved, createdAt));
            }
            if (startImmediately) {
                LocalDate planned = saved.getPlannedDate();
                LocalDateTime startedAt = planned != null && planned.isBefore(createdAt.toLocalDate())
                        ? planned.atTime(createdAt.toLocalTime()) : createdAt;
                changeStatus(saved, TaskStatus.IN_PROGRESS, null, latestActivityId(saved.getId()),
                        boardTime != null ? boardTime : startedAt);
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
        return save(task, status, completionNote, completionTransition, null);
    }

    @Transactional
    public Task save(Task task, TaskStatus status, String completionNote, CompletionTransition completionTransition,
                     LocalDateTime boardTime) {
        if (task.getId() == null) {
            task.setStatus(status != null ? status : TaskStatus.YET_TO_START);
            if (task.getStatus() == TaskStatus.COMPLETED && completionNote != null && !completionNote.isBlank()) {
                task.setCompletionNote(completionNote.trim());
            } else {
                task.setCompletionNote(null);
            }
            synchronizeCompletion(task, task.getStatus());
            return saveWithBoardTime(task, boardTime);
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
        boolean metadataChanged = !Objects.equals(saved.getName(), task.getName())
                || !Objects.equals(previousPlannedDate, task.getPlannedDate())
                || !Objects.equals(previousDeadline, task.getDeadline())
                || saved.getPriority() != task.getPriority()
                || !Objects.equals(saved.getCategory().getId(), task.getCategory().getId());
        if (metadataChanged && activityRepository != null && !activityRepository.existsByTaskIdAndBoardEffectiveAtIsNotNull(saved.getId())) {
            recordBoardDetails(saved, effectiveBoardStart(saved, saved.getCreatedAt()));
        }
        saved.setName(task.getName());
        if (!reopening) saved.setDescription(submittedNotes);
        if (!java.util.Objects.equals(saved.getPlannedDate(), task.getPlannedDate())
                || saved.getStatus().getBoardColumn() != targetStatus.getBoardColumn()) {
            saved.setBoardPosition(null);
        }
        saved.setPlannedDate(task.getPlannedDate());
        saved.setDeadline(task.getDeadline());
        saved.setPriority(task.getPriority());
        if (!Objects.equals(saved.getCategory().getId(), task.getCategory().getId())) saved.setCategoryBoardPosition(null, null);
        saved.setCategory(task.getCategory());
        if (metadataChanged) recordBoardDetails(saved, LocalDateTime.now());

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

    private LocalDateTime effectiveBoardStart(Task task, LocalDateTime createdAt) {
        LocalDateTime created = createdAt == null ? LocalDateTime.now() : createdAt;
        return task.getPlannedDate() != null && task.getPlannedDate().isBefore(created.toLocalDate())
                ? task.getPlannedDate().atStartOfDay() : created;
    }

    private void recordBoardDetails(Task task, LocalDateTime at) {
        if (activityRepository == null) return;
        TaskActivity details = insertActivity(task, TaskActivity.Action.BOARD_DETAILS, null, null, at, null);
        setBoardDetails(details, task, at);
    }

    private void setBoardDetails(TaskActivity details, Task task, LocalDateTime at) {
        details.setBoardDetails(at, task.getPlannedDate(), task.getDeadline(),
                task.getPriority() != null ? task.getPriority().name() : null);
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

    @Transactional
    public void changeBoardStatus(Long id, TaskStatus status, String completionNote) {
        Task task = getForUpdate(id);
        if (task.isArchived()) throw new BoardMoveRejectedException("Unarchive the task before changing its status.");
        if (task.getStatus() == TaskStatus.COMPLETED && task.getStatus().isBackwardBoardMoveTo(status)) {
            throw new BoardMoveRejectedException("Choose Undo or Rework and provide the board date for a backward move.");
        }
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

    @Override
    @Transactional
    public int lockCurrentIteration(Long id) {
        return getForUpdate(id).getIteration();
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
            int iter = workSessionIteration(log, starts);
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
        if (event != null) setBoardDetails(event, task, startedAt);
        if (event != null && !startedAt.equals(event.getOccurredAt())) {
            event.setOccurredAt(startedAt);
            activityRepository.save(event);
        }
        return event;
    }

    private void beginNewIteration(Task task, LocalDateTime startedAt, LocalDate previousPlannedDate, LocalDate previousDeadline) {
        int previousIteration = task.getIteration();
        if (timeLogs != null) {
            Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
            for (TaskTimeLog log : timeLogs.findByTaskIdOrderByStartedAtDesc(task.getId())) {
                if (log.getIterationNumber() == null) {
                    log.setIterationNumber(workSessionIteration(log, starts));
                }
            }
        }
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

    public Set<Long> rolloverPausedTaskIds(Collection<Long> ids) {
        if (activityRepository == null || ids.isEmpty()) return Set.of();
        Set<Long> paused = new java.util.HashSet<>();
        for (TaskActivity event : activityRepository.findByTaskIdInAndActionInOrderByOccurredAtAscIdAsc(
                ids, List.of(TaskActivity.Action.ROLLOVER_STOPPED, TaskActivity.Action.ROLLOVER_RESUMED))) {
            if (event.getAction() == TaskActivity.Action.ROLLOVER_STOPPED) paused.add(event.getTaskId());
            else paused.remove(event.getTaskId());
        }
        return paused;
    }

    public boolean isRolloverStopped(Long id) {
        if (activityRepository == null) return false;
        return activityRepository.findFirstByTaskIdAndActionInOrderByOccurredAtDesc(id,
                List.of(TaskActivity.Action.ROLLOVER_STOPPED, TaskActivity.Action.ROLLOVER_RESUMED))
                .map(event -> event.getAction() == TaskActivity.Action.ROLLOVER_STOPPED).orElse(false);
    }

    @Transactional
    public void setRolloverEnabled(Long id, boolean enabled) {
        Task task = getForUpdate(id);
        if (!enabled && (task.isArchived() || task.getStatus() == TaskStatus.COMPLETED || task.getStatus() == TaskStatus.BLOCKED
                || task.getPlannedDate() == null || !task.getPlannedDate().isBefore(LocalDate.now()))) {
            throw new IllegalArgumentException("Only an unfinished task carried over from an earlier day can stop rolling over.");
        }
        if (isRolloverStopped(id) == !enabled) return;
        recordActivity(task, enabled ? TaskActivity.Action.ROLLOVER_RESUMED : TaskActivity.Action.ROLLOVER_STOPPED,
                null, null, LocalDateTime.now(), null);
    }

    private boolean rolloverStoppedAt(List<TaskActivity> events, LocalDateTime cutoff) {
        boolean stopped = false;
        for (TaskActivity event : events) {
            if (event.getOccurredAt().isAfter(cutoff)) break;
            if (event.getAction() == TaskActivity.Action.ROLLOVER_STOPPED) stopped = true;
            else if (event.getAction() == TaskActivity.Action.ROLLOVER_RESUMED) stopped = false;
        }
        return stopped;
    }

    @Transactional
    public void archive(Long id) {
        Task task = getForUpdate(id);
        if (task.isArchived()) return;
        stopTimer(task, null);
        LocalDateTime now = LocalDateTime.now();
        task.setArchived(true);
        task.setArchivedAt(now);
        recordActivity(task, TaskActivity.Action.ARCHIVED, null, null, now, null);
    }

    @Transactional
    public void unarchive(Long id) {
        Task task = getForUpdate(id);
        if (task.getArchivedFromTaskId() != null) {
            throw new IllegalArgumentException("An iteration archive cannot be returned to the active board.");
        }
        if (!task.isArchived()) return;
        task.setArchived(false);
        task.setArchivedAt(null);
        recordActivity(task, TaskActivity.Action.UNARCHIVED, null, null, LocalDateTime.now(), null);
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
            task.setTimerSessionNote(normalizeSessionNote(note, 500));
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
        note = normalizeSessionNote(note, 500);
        String startNote = task.getTimerSessionNote();
        if (note == null) {
            note = startNote;
        } else if (startNote != null && !startNote.equals(note)) {
            note = startNote + "\n\n" + note;
        }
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
            log.setIterationNumber(task.getIteration());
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
        session.setNote(normalizeSessionNote(note, TaskTimeLog.MAX_NOTE_LENGTH));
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
            var otherBoundaries = timeLogs.findByTaskIdOrderByStartedAtDesc(taskId).stream()
                    .filter(item -> !item.getId().equals(sessionId))
                    .flatMap(item -> java.util.stream.Stream.of(item.getStartedAt(), item.getEndedAt()))
                    .collect(Collectors.toSet());
            var matchingEvents = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                    .filter(event -> event.getAction() == TaskActivity.Action.SESSION
                            && !otherBoundaries.contains(event.getOccurredAt())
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
        session.setNote(normalizeSessionNote(note, TaskTimeLog.MAX_NOTE_LENGTH));
        // The editor displays timestamps to the second. A note-only edit must preserve recorded timer intervals.
        if (startedAt.equals(session.getStartedAt().truncatedTo(ChronoUnit.SECONDS))
                && endedAt.equals(session.getEndedAt().truncatedTo(ChronoUnit.SECONDS))) {
            return;
        }
        if (endedAt.isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("Work sessions cannot end in the future.");
        }
        boolean overlaps = timeLogs.findByTaskIdOrderByStartedAtDesc(taskId).stream()
                .filter(other -> !other.getId().equals(sessionId))
                .anyMatch(other -> startedAt.isBefore(other.getEndedAt()) && endedAt.isAfter(other.getStartedAt()));
        if (overlaps) {
            throw new IllegalArgumentException("This work session overlaps another session for the task.");
        }
        if (task.getIteration() > 1 && taskIterations != null) {
            Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
            int originalIteration = workSessionIteration(session, starts);
            int originalStart = resolveIterationForTimestamp(session.getStartedAt(), starts);
            int originalEnd = resolveIterationForTimestamp(session.getEndedAt().isAfter(session.getStartedAt())
                    ? session.getEndedAt().minusNanos(1) : session.getEndedAt(), starts);
            int startIter = resolveIterationForTimestamp(startedAt, starts);
            int endIter = resolveIterationForTimestamp(endedAt.isAfter(startedAt) ? endedAt.minusNanos(1) : endedAt, starts);
            if (startIter != originalStart || endIter != originalEnd) {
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
            throw new IllegalArgumentException("The new times do not contain any recorded running time.");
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

    @Transactional(readOnly = true)
    public Map<Long, Long> boardIterationIds(Collection<Long> taskIds, Map<Long, Integer> iterationNumbers) {
        if (taskIterations == null || taskIds.isEmpty()) return Map.of();
        return taskIterations.findByTaskIdInOrderByIterationNumberAsc(taskIds).stream()
                .filter(item -> java.util.Objects.equals(iterationNumbers.get(item.getTask().getId()), item.getIterationNumber()))
                .collect(Collectors.toMap(item -> item.getTask().getId(), TaskIteration::getId));
    }

    @Transactional(readOnly = true)
    public TaskIteration resolveIterationLink(Long taskId, Long iterationId) {
        if (taskIterations == null) throw new ResourceNotFoundException("Iteration not found");
        TaskIteration iteration = taskIterations.findById(iterationId)
                .orElseThrow(() -> new ResourceNotFoundException("Iteration not found"));
        Task owner = iteration.getTask();
        for (int depth = 0; depth < 100; depth++) {
            if (owner.getId().equals(taskId)) {
                return iteration;
            }
            Long parent = owner.getArchivedFromTaskId();
            if (parent == null) break;
            if (parent.equals(taskId)) return iteration;
            owner = get(parent);
        }
        throw new ResourceNotFoundException("Iteration not found for this task");
    }

    @Transactional
    public void recordBoardRollback(Long id, CompletionTransition action, LocalDateTime cutoff,
                                    Integer firstRemoved, Integer lastRemoved, Long archiveId) {
        Task task = getForUpdate(id);
        String details = (action == CompletionTransition.REOPEN ? "Rework" : "Undo")
                + " at " + cutoff.toString().replace('T', ' ')
                + (firstRemoved == null ? "" : ". Iterations " + firstRemoved + "–" + lastRemoved
                    + (archiveId == null ? " permanently deleted" : " preserved in archive #" + archiveId));
        insertActivity(task, TaskActivity.Action.ROLLBACK, null, null, LocalDateTime.now(), details);
    }

    public List<Task> iterationArchives(Long taskId) {
        return repository.findByArchivedFromTaskIdOrderByCreatedAtDesc(taskId);
    }

    @Transactional
    public Task archiveNewerIterations(Long taskId, int retainThrough, TaskStatus retainedStatus) {
        Task active = requireIterationTarget(taskId, retainThrough);
        int previousLatest = active.getIteration();
        if (retainThrough >= previousLatest || active.getTimerStatus() != TaskTimerStatus.STOPPED) {
            throw new BoardMoveRejectedException("Refresh the task before archiving its newer iterations.");
        }
        List<TaskIteration> iterations = iterationsForTask(taskId);
        Map<Integer, LocalDateTime> starts = buildIterationStartMap(active, iterations);
        TaskIteration retained = iterations.stream().filter(item -> item.getIterationNumber() == retainThrough)
                .findFirst().orElseThrow(() -> new BoardMoveRejectedException("The selected iteration could not be restored."));
        List<TaskActivity> events = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId);
        List<TaskActivity> archivedEvents = events.stream()
                .filter(event -> resolveActivityIteration(event, starts, iterations) > retainThrough).toList();

        Task archive = new Task();
        archive.setArchivedFromTaskId(taskId);
        archive.setArchived(true);
        archive.setArchivedAt(LocalDateTime.now());
        archive.setName(active.getName());
        archive.setDescription(active.getDescription());
        archive.setCompletionNote(active.getCompletionNote());
        archive.setCompletedAt(active.getCompletedAt());
        archive.setCategory(active.getCategory());
        archive.setPriority(active.getPriority());
        archive.setPlannedDate(active.getPlannedDate());
        archive.setDeadline(active.getDeadline());
        archive.setStatus(active.getStatus());
        archive.setIteration(previousLatest - retainThrough);
        repository.save(archive);

        long transferredSeconds = 0;
        for (TaskTimeLog session : timeLogsForTask(taskId)) {
            int owner = workSessionIteration(session, starts);
            if (owner > retainThrough) {
                session.setTask(archive);
                session.setIterationNumber(owner - retainThrough);
                transferredSeconds += session.getDurationSeconds();
            } else {
                session.setIterationNumber(owner);
            }
        }
        archive.setTotalTimeSpentSeconds(transferredSeconds);
        active.setTotalTimeSpentSeconds(Math.max(0, active.getTotalTimeSpentSeconds() - transferredSeconds));
        for (TaskIteration item : iterations) {
            if (item.getIterationNumber() > retainThrough) {
                if (item.getOriginalIterationNumber() == null) {
                    item.setOriginalIterationNumber(item.getIterationNumber());
                }
                item.setIterationNumber(item.getIterationNumber() - retainThrough);
                item.setTask(archive);
            }
        }
        for (TaskActivity event : archivedEvents) event.setTaskId(archive.getId());

        active.setIteration(retainThrough);
        active.setStatus(retainedStatus);
        active.setDescription(retained.getTaskNotes());
        active.setCompletedAt(retained.getCompletedAt());
        active.setCompletionNote(retained.getCompletionNote());
        active.setPlannedDate(retained.getPlannedDate());
        active.setDeadline(retained.getDeadline());
        active.setBoardPosition(null);
        flushWithoutTaskActivity();
        return archive;
    }

    @Transactional(rollbackFor = java.io.IOException.class)
    public int deleteIteration(Long taskId, int iterationNumber,
                               com.productivity.framework.port.TaskTimelinePort timeline,
                               com.productivity.framework.port.TaskAttachmentPort attachments) throws java.io.IOException {
        Task task = getForUpdate(taskId);
        if (iterationNumber < 1 || iterationNumber > task.getIteration()) {
            throw new ResourceNotFoundException("Iteration not found");
        }
        if (task.getIteration() <= 1) {
            throw new IllegalArgumentException("Cannot delete the only iteration of a task. Move the task to Trash instead.");
        }
        if (iterationNumber == task.getIteration() && task.getTimerStatus() != TaskTimerStatus.STOPPED) {
            throw new IllegalArgumentException("Stop the timer before deleting the active iteration so its work session can be reviewed.");
        }
        Map<Integer, LocalDateTime> starts = attachmentIterationStartMap(taskId);
        timeline.deleteIterationProgress(taskId, iterationNumber);
        attachments.deleteIterationResources(taskId, iterationNumber, task.getIteration(), starts);
        return deleteIteration(taskId, iterationNumber);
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
            throw new IllegalArgumentException("Stop the timer before deleting the active iteration so its work session can be reviewed.");
        }

        if (timeLogs != null) {
            long removedSeconds = 0L;
            List<TaskTimeLog> removedLogs = new ArrayList<>();
            for (TaskTimeLog log : timeLogs.findByTaskIdOrderByStartedAtDesc(taskId)) {
                int owner = workSessionIteration(log, starts);
                if (owner == iterationNumber) {
                    removedLogs.add(log);
                    removedSeconds += log.getDurationSeconds();
                } else {
                    log.setIterationNumber(owner > iterationNumber ? owner - 1 : owner);
                }
            }
            if (!removedLogs.isEmpty()) {
                timeLogs.deleteAll(removedLogs);
                task.setTotalTimeSpentSeconds(Math.max(0L, task.getTotalTimeSpentSeconds() - removedSeconds));
            }
        }

        List<TaskIteration> stored = iterationsForTask(taskId);
        TaskStatus previousStatus = TaskStatus.YET_TO_START;
        LocalDateTime nextFirstStart = iterationNumber == 1 ? starts.get(2) : null;
        if (activityRepository != null) {
            List<TaskActivity> allEvents = activityRepository.findByTaskIdOrderByOccurredAtDescIdDesc(taskId);
            if (deletingCurrent) {
                previousStatus = allEvents.stream().filter(event -> event.getStatus() != null
                                && (event.getAction() == TaskActivity.Action.CREATED
                                    || event.getAction() == TaskActivity.Action.STATUS_CHANGED
                                    || event.getAction() == TaskActivity.Action.COMPLETED)
                                && resolveActivityIteration(event, starts, stored) == iterationNumber - 1)
                        .map(TaskActivity::getStatus).findFirst().orElse(TaskStatus.YET_TO_START);
            }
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
                task.setStatus(prevCompletedAt != null ? TaskStatus.COMPLETED : previousStatus);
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
        Map<Integer, LocalDateTime> starts = buildIterationStartMap(task);
        if (activity.getAction() == TaskActivity.Action.SESSION && !activity.getSessions().isEmpty()) {
            return workSessionIteration(activity.getSessions().get(0), starts);
        }
        return resolveActivityIteration(activity, starts, iterationsForTask(task.getId()));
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

    public int workSessionIteration(TaskTimeLog session, Map<Integer, LocalDateTime> iterationStarts) {
        return session.getIterationNumber() != null ? session.getIterationNumber()
                : resolveIterationForTimestamp(session.getStartedAt(), iterationStarts);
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

    private String normalizeSessionNote(String note, int maxLength) {
        if (note == null || note.isBlank()) return null;
        String trimmed = note.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException("Work session notes must be " + maxLength + " characters or fewer.");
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
