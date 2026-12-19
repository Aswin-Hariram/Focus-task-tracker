package com.productivity.task.repository;

import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskIteration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface TaskIterationRepository extends JpaRepository<TaskIteration, Long> {
    List<TaskIteration> findByTaskIdOrderByIterationNumberAsc(Long taskId);
    List<TaskIteration> findByTaskIdInOrderByIterationNumberAsc(Collection<Long> taskIds);
    Optional<TaskIteration> findByTaskIdAndIterationNumber(Long taskId, int iterationNumber);

    @Query("""
            select i from TaskIteration i join fetch i.task t left join fetch t.category
            where t.archived = false and i.iterationNumber < t.iteration
            """)
    List<TaskIteration> findPastIterationsForActiveTasks();

    @Query("""
            select i from TaskIteration i join fetch i.task t join fetch t.category
            where t.archived = false and t.iteration > 1 and i.iterationNumber <= t.iteration
              and ((i.startedAt >= :start and i.startedAt < :end)
                   or (i.completedAt >= :start and i.completedAt < :end))
            order by i.startedAt desc, i.id desc
            """)
    List<TaskIteration> findTableIterationsForDay(LocalDateTime start, LocalDateTime end);

    void deleteByTaskId(Long taskId);
}
