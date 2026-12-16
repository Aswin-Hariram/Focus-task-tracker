package com.productivity.framework.port;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Port supplying batched progress-update export projections from {@code productivity-progress}.
 */
public interface TaskProgressExportPort {
    Map<Long, List<ProgressItem>> progressByTaskIds(Collection<Long> taskIds);

    default Map<Long, Integer> progressCountsByTaskIds(Collection<Long> taskIds) {
        return Map.of();
    }

    record ProgressItem(Long id, Long taskId, int iteration, LocalDateTime recordedAt, String description,
                        String reminder, LocalDateTime createdAt, LocalDateTime updatedAt) {}
}
