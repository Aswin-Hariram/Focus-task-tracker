package com.productivity.core.port;

import java.time.LocalDateTime;

/**
 * Read-only port allowing workspace storage synchronization to look up trashed task metadata.
 */
public interface TaskTrashSummaryPort {
    DeletedTaskInfo deletedTaskSummary(Long taskId);

    record DeletedTaskInfo(Long id, String name, LocalDateTime deletedAt) {}
}
