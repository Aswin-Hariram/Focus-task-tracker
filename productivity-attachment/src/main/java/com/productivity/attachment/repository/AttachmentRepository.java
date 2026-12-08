package com.productivity.attachment.repository;

import com.productivity.attachment.entity.Attachment;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    List<Attachment> findByTaskIdOrderByCreatedAtDesc(Long taskId);
    List<Attachment> findByTaskIdInOrderByCreatedAtDesc(Collection<Long> taskIds);
    List<Attachment> findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(Long taskId);
    List<Attachment> findByProgressUpdateIdOrderByCreatedAtDesc(Long progressUpdateId);
    long countByTaskId(Long taskId);

    @Query("select item.taskId as taskId, count(item) as total from Attachment item where item.taskId in :taskIds group by item.taskId")
    List<TaskCount> countByTaskIds(@Param("taskIds") Collection<Long> taskIds);

    interface TaskCount {
        Long getTaskId();
        long getTotal();
    }
}
