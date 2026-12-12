package com.productivity.progress.repository;

import com.productivity.progress.entity.ProgressUpdate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProgressUpdateRepository extends JpaRepository<ProgressUpdate, Long> {
    Optional<ProgressUpdate> findFirstByTaskIdOrderByRecordedAtDesc(Long taskId);
    List<ProgressUpdate> findByTaskIdOrderByRecordedAtDesc(Long taskId);
    List<ProgressUpdate> findByTaskIdInOrderByRecordedAtDesc(Collection<Long> taskIds);
    List<ProgressUpdate> findByTaskIdAndIterationOrderByRecordedAtDesc(Long taskId, int iteration);
    long countByTaskId(Long taskId);

    @Query("select item.task.id as taskId, count(item) as total from ProgressUpdate item where item.task.id in :taskIds group by item.task.id")
    List<TaskCount> countByTaskIds(@Param("taskIds") Collection<Long> taskIds);

    interface TaskCount {
        Long getTaskId();
        long getTotal();
    }
}
