package com.productivity.task.service;

import com.productivity.category.entity.Category;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock
    private TaskRepository repository;

    @Mock
    private com.productivity.task.repository.TaskIterationRepository taskIterations;

    @Mock
    private TaskTimeLogRepository timeLogs;

    private TaskService service;

    @BeforeEach
    void setUp() {
        service = new TaskService(repository, taskIterations, timeLogs);
    }

    @Test
    void testGetFoundAndNotFound() {
        Task task = new Task();
        task.setId(10L);
        task.setName("Write documentation");
        when(repository.findById(10L)).thenReturn(Optional.of(task));
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThat(service.get(10L).getName()).isEqualTo("Write documentation");
        assertThatThrownBy(() -> service.get(99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void testSaveValidTask() {
        Task task = new Task();
        task.setName("Deploy update");
        task.setPlannedDate(LocalDate.now());
        task.setDeadline(LocalDate.now().plusDays(2));
        task.setStatus(TaskStatus.YET_TO_START);
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Task saved = service.save(task);
        assertThat(saved.getName()).isEqualTo("Deploy update");
    }

    @Test
    void testSaveTaskWithDeadlineBeforePlannedDateThrows() {
        Task task = new Task();
        task.setName("Invalid task");
        task.setPlannedDate(LocalDate.now());
        task.setDeadline(LocalDate.now().minusDays(1));

        assertThatThrownBy(() -> service.save(task))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Deadline cannot be earlier than the planned date");
    }

    @Test
    void testChangeStatusToCompletedSetsTimestamp() {
        Task task = new Task();
        task.setId(1L);
        task.setName("Task");
        task.setStatus(TaskStatus.IN_PROGRESS);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(task));

        service.changeStatus(1L, TaskStatus.COMPLETED, "Done successfully");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(task.getCompletedAt()).isNotNull();
        assertThat(task.getCompletionNote()).isEqualTo("Done successfully");
    }

    @Test
    void testArchiveAndSearch() {
        Task task = new Task();
        task.setId(1L);
        task.setArchived(false);
        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(task));

        service.archive(1L);
        assertThat(task.isArchived()).isTrue();

        when(repository.search("test", 1L, TaskStatus.IN_PROGRESS, Priority.HIGH)).thenReturn(List.of(task));
        List<Task> results = service.search("test", 1L, TaskStatus.IN_PROGRESS, Priority.HIGH);
        assertThat(results).hasSize(1);
    }

    @Test
    void testStartReworkAdvancesIterationAndResetsCompletion() {
        Task task = new Task();
        task.setId(10L);
        task.setName("Deploy update");
        task.setDescription("Shared description");
        task.setPlannedDate(LocalDate.now().minusDays(2));
        task.setDeadline(LocalDate.now().minusDays(1));
        task.setStatus(TaskStatus.COMPLETED);
        task.setCompletedAt(java.time.LocalDateTime.now().minusDays(1));
        task.setCompletionNote("First completion");
        task.setIteration(1);

        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));

        LocalDate newPlanned = LocalDate.now();
        LocalDate newDeadline = LocalDate.now().plusDays(3);
        Task reworked = service.startRework(10L, newPlanned, newDeadline, "Second iteration notes");

        assertThat(reworked.getIteration()).isEqualTo(2);
        assertThat(reworked.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
        assertThat(reworked.getCompletedAt()).isNull();
        assertThat(reworked.getCompletionNote()).isNull();
        assertThat(reworked.getDescription()).isEqualTo("Second iteration notes");
        assertThat(reworked.getPlannedDate()).isEqualTo(newPlanned);
        assertThat(reworked.getDeadline()).isEqualTo(newDeadline);
        verify(taskIterations, atLeastOnce()).save(any());
    }

    @Test
    void populatesReopenedIterationLabelsOnHistoryActivities() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 1, 9, 0);
        LocalDateTime iterationOneCompletedAt = LocalDateTime.of(2026, 12, 2, 10, 0);
        LocalDateTime iterationTwoStartedAt = LocalDateTime.of(2026, 12, 2, 10, 1);
        Task task = new Task();
        task.setId(12L);
        task.setIteration(2);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.restoreAuditTimestamps(createdAt, iterationTwoStartedAt);

        TaskIteration first = new TaskIteration();
        first.setIterationNumber(1);
        first.setStartedAt(createdAt);
        first.setCompletedAt(iterationOneCompletedAt);
        TaskIteration second = new TaskIteration();
        second.setIterationNumber(2);
        second.setStartedAt(iterationTwoStartedAt);

        TaskActivity activity = new TaskActivity(12L, "Rework task", 1L, "Work", "#2563EB",
                TaskActivity.Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START,
                iterationTwoStartedAt.plusMinutes(5), null);
        when(repository.findAllById(List.of(12L))).thenReturn(List.of(task));
        when(taskIterations.findByTaskIdOrderByIterationNumberAsc(12L)).thenReturn(List.of(first, second));

        service.populateActivityIterations(List.of(activity));

        assertThat(activity.getIterationNumber()).isEqualTo(2);
        assertThat(activity.isReopenedIteration()).isTrue();
    }

    @Test
    void testStartReworkWithNoDeadlineClearsDeadline() {
        Task task = new Task();
        task.setId(15L);
        task.setName("Old task");
        task.setPlannedDate(LocalDate.now().minusDays(3));
        task.setDeadline(LocalDate.now().minusDays(1));
        task.setStatus(TaskStatus.COMPLETED);
        task.setIteration(1);

        when(repository.findByIdForUpdate(15L)).thenReturn(Optional.of(task));

        Task reworked = service.startRework(15L, LocalDate.now(), null, "");

        assertThat(reworked.getIteration()).isEqualTo(2);
        assertThat(reworked.getDeadline()).isNull();
    }

    @Test
    void testDeleteTask() {
        Task task = new Task();
        task.setId(5L);
        when(repository.findByIdForUpdate(5L)).thenReturn(Optional.of(task));

        service.delete(5L);
        verify(repository).delete(task);
        verify(timeLogs).deleteByTaskId(5L);
    }

    @Test
    void testStartTimerSetsRunningForInProgressTask() {
        Task task = new Task();
        task.setId(10L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Task updated = service.startTimer(10L);
        assertThat(updated.getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);
        assertThat(updated.getTimerStartedAt()).isNotNull();
        assertThat(updated.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
    }

    @Test
    void cannotStartTimerOnArchivedInProgressTask() {
        Task task = new Task();
        task.setId(10L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setArchived(true);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> service.startTimer(10L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unarchive");
        assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        verify(repository, never()).save(any(Task.class));
    }

    @Test
    void testMultipleTasksCanRunSimultaneously() {
        Task task1 = new Task();
        task1.setId(1L);
        task1.setName("Task 1");
        task1.setStatus(TaskStatus.IN_PROGRESS);

        Task task2 = new Task();
        task2.setId(2L);
        task2.setName("Task 2");
        task2.setStatus(TaskStatus.IN_PROGRESS);

        when(repository.findByIdForUpdate(1L)).thenReturn(Optional.of(task1));
        when(repository.findByIdForUpdate(2L)).thenReturn(Optional.of(task2));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.startTimer(1L);
        service.startTimer(2L);

        assertThat(task1.getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);
        assertThat(task2.getTimerStatus()).isEqualTo(TaskTimerStatus.RUNNING);

        when(repository.findByTimerStatus(TaskTimerStatus.RUNNING)).thenReturn(List.of(task1, task2));
        List<Task> active = service.getActiveTimers();
        assertThat(active).hasSize(2).contains(task1, task2);
    }

    @Test
    void testPauseTimerRecordsAccumulatedTime() {
        Task task = new Task();
        task.setId(10L);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(java.time.LocalDateTime.now().minusSeconds(30));
        task.setTimerAccumulatedSeconds(15L);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Task paused = service.pauseTimer(10L);
        assertThat(paused.getTimerStatus()).isEqualTo(TaskTimerStatus.PAUSED);
        assertThat(paused.getTimerStartedAt()).isNull();
        assertThat(paused.getTimerAccumulatedSeconds()).isGreaterThanOrEqualTo(45L);
    }

    @Test
    void testStopTimerLogsSessionAndResets() {
        Task task = new Task();
        task.setId(10L);
        task.setTimerStatus(TaskTimerStatus.PAUSED);
        task.setTimerAccumulatedSeconds(60L);
        task.setTotalTimeSpentSeconds(120L);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Task stopped = service.stopTimer(10L, "Sprint work");
        assertThat(stopped.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(stopped.getTimerStartedAt()).isNull();
        assertThat(stopped.getTimerAccumulatedSeconds()).isEqualTo(0L);
        assertThat(stopped.getTotalTimeSpentSeconds()).isEqualTo(180L);
        verify(timeLogs).save(any(TaskTimeLog.class));
    }

    @Test
    void sessionKeepsStartNoteWhenStoppedWithoutAnotherNote() {
        Task task = new Task();
        task.setId(10L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.startTimer(10L, "  Review the plan  ");
        service.pauseTimer(10L);
        service.startTimer(10L);
        service.stopTimer(10L, "");

        var session = org.mockito.ArgumentCaptor.forClass(TaskTimeLog.class);
        verify(timeLogs).save(session.capture());
        assertThat(session.getValue().getNote()).isEqualTo("Review the plan");
        assertThat(task.getTimerSessionNote()).isNull();
    }

    @Test
    void testChangeStatusToCompletedAutoStopsTimer() {
        Task task = new Task();
        task.setId(10L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(java.time.LocalDateTime.now().minusSeconds(10));
        task.setTimerAccumulatedSeconds(50L);
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.changeStatus(10L, TaskStatus.COMPLETED, "Done");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(task.getTotalTimeSpentSeconds()).isGreaterThanOrEqualTo(60L);
    }

    @Test
    void testOverdueExcludesCompletedAndBlocked() {
        when(repository.findByDeadlineBeforeAndStatusNotInAndArchivedFalseOrderByDeadlineAsc(any(), eq(TaskService.NON_OVERDUE_STATUSES)))
                .thenReturn(List.of());

        List<Task> overdue = service.overdue();
        assertThat(overdue).isEmpty();
        verify(repository).findByDeadlineBeforeAndStatusNotInAndArchivedFalseOrderByDeadlineAsc(any(), eq(TaskService.NON_OVERDUE_STATUSES));
    }

    @Test
    void testTaskIsOverdueProperty() {
        Task task = new Task();
        task.setDeadline(LocalDate.now().minusDays(1));

        task.setStatus(TaskStatus.IN_PROGRESS);
        assertThat(task.isOverdue()).isTrue();

        task.setStatus(TaskStatus.YET_TO_START);
        assertThat(task.isOverdue()).isTrue();

        task.setStatus(TaskStatus.COMPLETED);
        assertThat(task.isOverdue()).isFalse();

        task.setStatus(TaskStatus.BLOCKED);
        assertThat(task.isOverdue()).isFalse();
    }

    @Test
    void testForBoardCallsRolloverExcludingCompletedAndBlocked() {
        LocalDate today = LocalDate.now();
        Task t1 = new Task();
        t1.setId(1L);
        t1.setName("Active task");
        when(repository.findForBoardWithRollover(eq(today), eq(TaskStatus.COMPLETED), eq(TaskStatus.BLOCKED),
                eq(today.atStartOfDay()), eq(today.plusDays(1).atStartOfDay()))).thenReturn(List.of(t1));

        List<Task> boardTasks = service.forBoard(today);
        assertThat(boardTasks).containsExactly(t1);
        verify(repository).findForBoardWithRollover(eq(today), eq(TaskStatus.COMPLETED), eq(TaskStatus.BLOCKED),
                eq(today.atStartOfDay()), eq(today.plusDays(1).atStartOfDay()));
    }

    @Test
    void historicalBoardCarriesPendingTasksUntilCompletion() {
        LocalDate day = LocalDate.now().minusDays(3);
        Task pending = new Task();
        pending.setId(1L);
        pending.setPlannedDate(day.minusDays(1));
        Task finishedLater = new Task();
        finishedLater.setId(2L);
        finishedLater.setPlannedDate(day.minusDays(1));
        finishedLater.setStatus(TaskStatus.COMPLETED);
        finishedLater.setCompletedAt(day.plusDays(1).atTime(12, 0));
        when(repository.findByPlannedDateLessThanEqualAndArchivedFalseOrderByBoardPositionAscIdAsc(day.plusDays(2)))
                .thenReturn(List.of(pending, finishedLater));

        var boards = service.boardHistory(day, day.plusDays(2));
        assertThat(boards.get(day)).extracting(Task::getStatus)
                .containsExactly(TaskStatus.YET_TO_START, TaskStatus.YET_TO_START);
        assertThat(boards.get(day.plusDays(1))).extracting(Task::getStatus)
                .containsExactly(TaskStatus.YET_TO_START, TaskStatus.COMPLETED);
        assertThat(boards.get(day.plusDays(2))).extracting(Task::getId).containsExactly(pending.getId());
        assertThat(finishedLater.getStatus()).isEqualTo(TaskStatus.COMPLETED);
    }

    @Test
    void testSaveNewTaskSkipsDuplicateCreatedActivityWhenAlreadyRecordedByTrigger() {
        var activityRepo = mock(com.productivity.task.repository.TaskActivityRepository.class);
        var serviceWithActivity = new TaskService(repository, taskIterations, timeLogs, activityRepo);

        Task task = new Task();
        task.setName("Aswin8055's Org");
        task.setPlannedDate(LocalDate.now());

        when(repository.save(any(Task.class))).thenAnswer(invocation -> {
            Task t = invocation.getArgument(0);
            t.setId(50L);
            return t;
        });

        com.productivity.task.entity.TaskActivity existingCreated = new com.productivity.task.entity.TaskActivity(
                50L, "Aswin8055's Org", 1L, "General", "#64748b",
                com.productivity.task.entity.TaskActivity.Action.CREATED,
                TaskStatus.YET_TO_START, null, java.time.LocalDateTime.now(), null
        );
        when(activityRepo.findByTaskIdOrderByOccurredAtDescIdDesc(50L)).thenReturn(List.of(existingCreated));

        serviceWithActivity.save(task, TaskStatus.YET_TO_START, null);

        verify(activityRepo, never()).save(any());
    }

    @Test
    void testChangeStatusLeavingInProgressPausesOrStopsRunningTimer() {
        Task pendingTask = new Task();
        pendingTask.setId(11L);
        pendingTask.setStatus(TaskStatus.IN_PROGRESS);
        pendingTask.setBoardPosition(2);
        pendingTask.setTimerStatus(TaskTimerStatus.RUNNING);
        pendingTask.setTimerStartedAt(java.time.LocalDateTime.now().minusSeconds(20));
        when(repository.findByIdForUpdate(11L)).thenReturn(Optional.of(pendingTask));

        service.changeStatus(11L, TaskStatus.YET_TO_START, null);
        assertThat(pendingTask.getStatus()).isEqualTo(TaskStatus.YET_TO_START);
        assertThat(pendingTask.getTimerStatus()).isEqualTo(TaskTimerStatus.PAUSED);
        assertThat(pendingTask.getTimerStartedAt()).isNull();
        assertThat(pendingTask.getBoardPosition()).isNull();

        Task blockedTask = new Task();
        blockedTask.setId(12L);
        blockedTask.setStatus(TaskStatus.IN_PROGRESS);
        blockedTask.setBoardPosition(1);
        blockedTask.setTimerStatus(TaskTimerStatus.RUNNING);
        blockedTask.setTimerStartedAt(java.time.LocalDateTime.now().minusSeconds(15));
        when(repository.findByIdForUpdate(12L)).thenReturn(Optional.of(blockedTask));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.changeStatus(12L, TaskStatus.BLOCKED, "Waiting on dependency");
        assertThat(blockedTask.getStatus()).isEqualTo(TaskStatus.BLOCKED);
        assertThat(blockedTask.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(blockedTask.getTotalTimeSpentSeconds()).isGreaterThanOrEqualTo(15L);
        assertThat(blockedTask.getBoardPosition()).isNull();
    }

    @Test
    void testRollbackTargetsInspectsActivityHistory() {
        var activityRepo = mock(com.productivity.task.repository.TaskActivityRepository.class);
        var serviceWithActivity = new TaskService(repository, taskIterations, timeLogs, activityRepo);
        var now = java.time.LocalDateTime.now();

        when(activityRepo.findByTaskIdOrderByOccurredAtDescIdDesc(20L)).thenReturn(List.of(
                new com.productivity.task.entity.TaskActivity(20L, "Task", 1L, "Work", "#2563EB",
                        com.productivity.task.entity.TaskActivity.Action.COMPLETED, TaskStatus.COMPLETED, TaskStatus.IN_PROGRESS, now, null),
                new com.productivity.task.entity.TaskActivity(20L, "Task", 1L, "Work", "#2563EB",
                        com.productivity.task.entity.TaskActivity.Action.CREATED, TaskStatus.YET_TO_START, null, now.minusHours(1), null)
        ));

        assertThat(serviceWithActivity.rollbackTargets(20L))
                .containsExactlyInAnyOrder(TaskStatus.IN_PROGRESS, TaskStatus.YET_TO_START);
    }

    @Test
    void testUpdateDescriptionAllowsClearAndRejectsTooLongValue() {
        Task task = new Task();
        task.setId(21L);
        task.setDescription("Old description");
        when(repository.findByIdForUpdate(21L)).thenReturn(Optional.of(task));

        service.updateDescription(21L, null);
        assertThat(task.getDescription()).isNull();

        assertThatThrownBy(() -> service.updateDescription(21L, "x".repeat(Task.MAX_DESCRIPTION_LENGTH + 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("3,000 characters");
    }

    @Test
    void testPauseTimerWithClockMovedBackwardCreatesNoNegativeInterval() {
        Task task = new Task();
        task.setId(22L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(java.time.LocalDateTime.now().plusHours(1));
        task.setTimerSessionStartedAt(task.getTimerStartedAt());
        when(repository.findByIdForUpdate(22L)).thenReturn(Optional.of(task));

        service.pauseTimer(22L);

        assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.PAUSED);
        assertThat(task.recordedTimerIntervals()).hasSize(1);
        assertThat(task.recordedTimerIntervals().get(0).end())
                .isAfterOrEqualTo(task.recordedTimerIntervals().get(0).start());
        assertThat(task.getTotalTimeSpentSeconds()).isZero();
    }

    @Test
    void testStopTimerWithClockMovedBackwardCreatesValidSession() {
        Task task = new Task();
        task.setId(23L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        LocalDateTime futureStart = java.time.LocalDateTime.now().plusHours(2);
        task.setTimerStartedAt(futureStart);
        task.setTimerSessionStartedAt(futureStart);
        when(repository.findByIdForUpdate(23L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.stopTimer(23L, "Stopped during clock rollback");

        assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        verify(timeLogs).save(argThat(log ->
                !log.getEndedAt().isBefore(log.getStartedAt())
                        && log.getDurationSeconds() >= 1));
    }

    @Test
    void testDeleteStopsRunningTimerBeforeRemovingTask() {
        Task task = new Task();
        task.setId(24L);
        task.setName("Running task");
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setTimerStatus(TaskTimerStatus.RUNNING);
        task.setTimerStartedAt(java.time.LocalDateTime.now().minusSeconds(30));
        task.setTimerSessionStartedAt(task.getTimerStartedAt());
        when(repository.findByIdForUpdate(24L)).thenReturn(Optional.of(task));
        when(repository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.delete(24L);

        assertThat(task.getTimerStatus()).isEqualTo(TaskTimerStatus.STOPPED);
        assertThat(task.getTimerStartedAt()).isNull();
        verify(timeLogs).save(any(TaskTimeLog.class));
        verify(timeLogs).deleteByTaskId(24L);
        verify(repository).delete(task);
    }

    @Test
    void testReworkSnapshotsScheduleAndRejectsOutOfOrderTimelineReopen() {
        LocalDate iter1Planned = LocalDate.now().minusDays(2);
        LocalDate iter1Deadline = LocalDate.now().plusDays(1);
        Task task = new Task();
        task.setId(30L);
        task.setName("Multi-iteration task");
        task.setStatus(TaskStatus.COMPLETED);
        task.setCompletedAt(LocalDateTime.now().minusHours(2));
        task.setPlannedDate(iter1Planned);
        task.setDeadline(iter1Deadline);
        task.setDescription("Iter 1 plan");
        when(repository.findByIdForUpdate(30L)).thenReturn(Optional.of(task));

        assertThatThrownBy(() -> service.reopenFromTimeline(task, task.getCompletedAt().minusMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before the previous iteration completed");

        LocalDate iter2Planned = LocalDate.now();
        Task reworked = service.startRework(30L, iter2Planned, iter2Planned.plusDays(4), "Iter 2 plan");
        assertThat(reworked.getIteration()).isEqualTo(2);
        verify(taskIterations, atLeastOnce()).save(argThat(iter ->
                iter.getIterationNumber() == 1
                        && iter1Planned.equals(iter.getPlannedDate())
                        && iter1Deadline.equals(iter.getDeadline())
                        && "Iter 1 plan".equals(iter.getTaskNotes())));
    }

    @Test
    void testBoardHistoryIncludesReworkedTaskOnOriginalIterationPlannedDate() {
        LocalDate day = LocalDate.now().minusDays(4);
        Task task = new Task();
        task.setId(31L);
        task.setName("Reworked later");
        task.setIteration(2);
        task.setStatus(TaskStatus.IN_PROGRESS);
        task.setPlannedDate(LocalDate.now());
        com.productivity.task.entity.TaskIteration iter1 = new com.productivity.task.entity.TaskIteration();
        iter1.setTask(task);
        iter1.setIterationNumber(1);
        iter1.setStartedAt(day.atTime(9, 0));
        iter1.setPlannedDate(day);
        iter1.setCompletedAt(day.atTime(17, 0));
        iter1.setTaskNotes("First round notes");

        when(repository.findByPlannedDateLessThanEqualAndArchivedFalseOrderByBoardPositionAscIdAsc(day.plusDays(1)))
                .thenReturn(List.of());
        when(repository.findHistoricalBoardCandidates(day.plusDays(1), day.plusDays(2).atStartOfDay()))
                .thenReturn(List.of(task));
        when(taskIterations.findByTaskIdInOrderByIterationNumberAsc(java.util.Set.of(31L))).thenReturn(List.of(iter1));

        var boards = service.boardHistory(day, day.plusDays(1));
        assertThat(boards.get(day)).singleElement().satisfies(snapshot -> {
            assertThat(snapshot.getIteration()).isEqualTo(1);
            assertThat(snapshot.getStatus()).isEqualTo(TaskStatus.COMPLETED);
            assertThat(snapshot.getDescription()).isEqualTo("First round notes");
        });
        assertThat(boards.get(day.plusDays(1))).isEmpty();
    }
}
