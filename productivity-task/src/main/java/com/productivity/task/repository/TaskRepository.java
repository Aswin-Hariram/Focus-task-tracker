package com.productivity.task.repository;

import com.productivity.task.entity.Task;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRepository extends JpaRepository<Task, Long> {
    @Query("select t.id, t.updatedAt from Task t order by t.id")
    List<Object[]> findTaskRevisionRows();

    List<Task> findByPlannedDateAndArchivedFalseOrderByPriorityDescCreatedAtAsc(LocalDate date);
    List<Task> findByPlannedDateLessThanEqualAndArchivedFalseOrderByBoardPositionAscIdAsc(LocalDate end);
    List<Task> findByPlannedDateBetweenAndArchivedFalse(LocalDate start, LocalDate end);
    List<Task> findByStatusAndArchivedFalseOrderByCompletedAtDesc(TaskStatus status);
    List<Task> findByDeadlineBeforeAndStatusNotInAndArchivedFalseOrderByDeadlineAsc(LocalDate date, java.util.Collection<TaskStatus> statuses);
    List<Task> findByDeadlineBeforeAndStatusNotAndArchivedFalseOrderByDeadlineAsc(LocalDate date, TaskStatus status);
    List<Task> findByStarredTrueAndArchivedFalseOrderByStarredAtDescCreatedAtDesc();
    List<Task> findByTimerStatus(TaskTimerStatus timerStatus);
    List<Task> findByTimerStatusAndArchivedFalse(TaskTimerStatus timerStatus);
    List<Task> findByTimerStatusInAndArchivedFalse(java.util.Collection<TaskTimerStatus> timerStatuses);
    @Query("""
            select task from Task task
            where task.archived = false
              and task.timerStatus <> :stopped
              and (:category is null or task.category.id = :category)
              and (:query = '' or lower(task.name) like lower(concat('%', :query, '%'))
                   or lower(coalesce(task.description, '')) like lower(concat('%', :query, '%')))
            """)
    List<Task> findOpenTimerTasks(String query, Long category, TaskTimerStatus stopped);
    List<Task> findByArchivedFromTaskIdOrderByCreatedAtDesc(Long taskId);
    Optional<Task> findFirstByTimerStatus(TaskTimerStatus timerStatus);
    long countByStatusAndArchivedFalse(TaskStatus status);
    long countByArchivedFalse();
    long countByArchivedTrue();
    long countByPlannedDateAndArchivedFalse(LocalDate date);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.id = :id")
    Optional<Task> findByIdForUpdate(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.id in :ids order by t.id asc")
    List<Task> findAllByIdForUpdate(@Param("ids") java.util.Collection<Long> ids);

    @Modifying
    @Query("update Task t set t.createdAt = :correctedAt where t.id = :id and t.createdAt = :previousAt")
    int correctCreatedAt(Long id, LocalDateTime previousAt, LocalDateTime correctedAt);

    @Query("select distinct t.plannedDate from Task t where t.archived = false and t.plannedDate between :start and :end")
    List<LocalDate> findActivePlannedDates(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Query("select count(t) from Task t where t.archived = false and t.completedAt >= :start and t.completedAt < :end")
    long countByCompletedAtBetween(LocalDateTime start, LocalDateTime end);
    @Query("select count(t) from Task t where t.archived = false and t.createdAt >= :start and t.createdAt < :end")
    long countByCreatedAtBetweenAndArchivedFalse(LocalDateTime start, LocalDateTime end);

    @Query("select t from Task t where t.archived = false and " +
           "(:query is null or :query = '' or lower(t.name) like lower(concat('%', :query, '%')) or lower(coalesce(t.description,'')) like lower(concat('%', :query, '%'))) and " +
           "(:categoryId is null or t.category.id = :categoryId) and " +
           "(:status is null or t.status = :status) and " +
           "(:priority is null or t.priority = :priority) " +
           "order by t.createdAt desc")
    List<Task> search(@Param("query") String query,
                     @Param("categoryId") Long categoryId,
                     @Param("status") TaskStatus status,
                     @Param("priority") com.productivity.task.enums.Priority priority);

    default List<Task> search(String query, Long categoryId) {
        return search(query, categoryId, null, null);
    }

    @Query("select t.category.name, count(t) from Task t where t.archived = false group by t.category.name order by count(t) desc")
    List<Object[]> countByCategory();

    @Query("select t.category.name, count(t), sum(case when t.status = 'COMPLETED' then 1 else 0 end) " +
           "from Task t where t.archived = false group by t.category.name order by count(t) desc")
    List<Object[]> completionByCategory();

    @Query("select t from Task t where t.status = 'COMPLETED' and t.archived = false and " +
           "(lower(t.name) like lower(concat('%', :query, '%')) " +
           "or lower(coalesce(t.description, '')) like lower(concat('%', :query, '%')) " +
           "or lower(coalesce(t.completionNote, '')) like lower(concat('%', :query, '%'))) and " +
           "(:categoryId is null or t.category.id = :categoryId) and " +
           "t.completedAt >= :completedFrom and t.completedAt < :completedBefore order by t.completedAt desc")
    List<Task> searchCompleted(@Param("query") String query, @Param("categoryId") Long categoryId,
                               @Param("completedFrom") LocalDateTime completedFrom,
                               @Param("completedBefore") LocalDateTime completedBefore);

    String ROLLOVER_PAUSED = """
            exists (select a from TaskActivity a where a.taskId = t.id and a.action = 'ROLLOVER_STOPPED'
            and a.occurredAt < :todayEnd and not exists (select r from TaskActivity r where r.taskId = t.id
            and r.action = 'ROLLOVER_RESUMED' and r.id > a.id and r.occurredAt < :todayEnd))
            """;

    @Query("select t from Task t where t.archived = false and (" +
           "t.plannedDate = :today or " +
           "(t.plannedDate < :today and ((t.status not in ('COMPLETED', 'BLOCKED') and not " + ROLLOVER_PAUSED + ") or " +
           "(t.completedAt >= :todayStart and t.completedAt < :todayEnd) or " +
           "(t.status = 'BLOCKED' and exists (select a from TaskActivity a where a.taskId = t.id " +
           "and a.action = 'STATUS_CHANGED' and a.status = 'BLOCKED' " +
           "and a.occurredAt >= :todayStart and a.occurredAt < :todayEnd))))) " +
           "order by t.priority desc, t.plannedDate asc, t.createdAt asc")
    List<Task> findForBoardWithRollover(@Param("today") LocalDate today,
                                       @Param("todayStart") LocalDateTime todayStart,
                                       @Param("todayEnd") LocalDateTime todayEnd);

    @Query("""
            select t from Task t join fetch t.category
            where t.archived = true and t.archivedFromTaskId is null and t.archivedAt >= :firstDay
              and (t.plannedDate <= :end or exists (select 1 from TaskIteration i where i.task = t
                   and (i.plannedDate <= :end or i.startedAt < :endExclusive)))
            order by t.boardPosition asc, t.id asc
            """)
    List<Task> findTasksArchivedAfterBoardStart(@Param("firstDay") LocalDateTime firstDay,
                                                @Param("end") LocalDate end,
                                                @Param("endExclusive") LocalDateTime endExclusive);

    @Query("""
            select t from Task t join fetch t.category
            where (t.archived = false or (t.archivedFromTaskId is null and t.archivedAt > :firstDay))
              and exists (select a from TaskActivity a where a.taskId = t.id
                  and a.boardPlannedDate <= :end and a.boardEffectiveAt < :endExclusive)
            """)
    List<Task> findTasksHistoricallyPlanned(@Param("firstDay") LocalDateTime firstDay, @Param("end") LocalDate end,
                                             @Param("endExclusive") LocalDateTime endExclusive);

    @Query("""
            select distinct t from Task t join fetch t.category
            where t.archived = false
              and exists (
                  select 1 from TaskIteration i
                  where i.task = t
                    and i.iterationNumber < t.iteration
                    and (i.plannedDate <= :end or (i.plannedDate is null and i.startedAt < :endExclusive))
              )
            """)
    List<Task> findHistoricalBoardCandidates(@Param("end") LocalDate end, @Param("endExclusive") LocalDateTime endExclusive);
}
