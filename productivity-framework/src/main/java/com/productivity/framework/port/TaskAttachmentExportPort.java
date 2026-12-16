package com.productivity.framework.port;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Port supplying batched attachment and reference-link export projections from {@code productivity-attachment}.
 */
public interface TaskAttachmentExportPort {
    Map<Long, List<AttachmentItem>> attachmentsByTaskIds(Collection<Long> taskIds);

    Map<Long, List<LinkItem>> linksByTaskIds(Collection<Long> taskIds);

    record AttachmentItem(Long id, Long taskId, Long progressUpdateId, Integer iterationNumber, String originalName,
                          String contentType, long sizeBytes, LocalDateTime createdAt, LocalDateTime updatedAt) {
        public AttachmentItem(Long id, Long taskId, Long progressUpdateId, String originalName,
                              String contentType, long sizeBytes, LocalDateTime createdAt, LocalDateTime updatedAt) {
            this(id, taskId, progressUpdateId, null, originalName, contentType, sizeBytes, createdAt, updatedAt);
        }
    }

    record LinkItem(Long id, Long taskId, Long progressUpdateId, Integer iterationNumber, String label, String url,
                    LocalDateTime createdAt, LocalDateTime updatedAt) {
        public LinkItem(Long id, Long taskId, Long progressUpdateId, String label, String url,
                        LocalDateTime createdAt, LocalDateTime updatedAt) {
            this(id, taskId, progressUpdateId, null, label, url, createdAt, updatedAt);
        }
    }
}
