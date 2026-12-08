package com.productivity.task.repository;

import com.productivity.task.entity.TaskTimeLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TaskTimeLogRepository extends JpaRepository<TaskTimeLog, Long> {
    List<TaskTimeLog> findByTaskIdOrderByStartedAtDesc(Long taskId);
    List<TaskTimeLog> findByTaskIdInOrderByStartedAtDesc(Collection<Long> taskIds);
    Optional<TaskTimeLog> findByIdAndTaskId(Long id, Long taskId);
    @Query("""
            select log from TaskTimeLog log join log.task task
            where task.archived = false
              and (:category is null or task.category.id = :category)
              and (:query = '' or lower(task.name) like lower(concat('%', :query, '%'))
                   or lower(coalesce(task.description, '')) like lower(concat('%', :query, '%')))
            """)
    List<TaskTimeLog> findForWorkSummary(String query, Long category);
    @Query("""
            select log from TaskTimeLog log join fetch log.task task left join fetch task.category
            where log.startedAt < :end and log.endedAt >= :start
            order by log.endedAt desc, log.id desc
            """)
    List<TaskTimeLog> findOverlapping(LocalDateTime start, LocalDateTime end);

    void deleteByTaskId(Long taskId);
}
