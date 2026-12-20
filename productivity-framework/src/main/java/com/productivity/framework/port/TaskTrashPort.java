package com.productivity.framework.port;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Port decoupling task soft-delete and trash management UI from backup/archive internals.
 */
public interface TaskTrashPort {
    String deleteTask(Long id) throws IOException;

    RestoredTask undoTaskDeletion(Long id) throws IOException;

    List<DeletedTaskSummary> deletedTasks();

    default List<HistoricalBoardCard> historicalBoardCards(LocalDateTime cutoff) { return List.of(); }

    record HistoricalBoardCard(Long id, String name, Long categoryId, String categoryName, String categoryColor,
                               String priority, String status, java.time.LocalDate plannedDate, java.time.LocalDate deadline,
                               int iteration, long seconds) {}

    TrashMetrics trashMetrics();

    DeletedTaskPreviewView previewDeletedTask(Long id) throws IOException;

    TrashDownload deletedAttachment(Long deletedTaskId, Long fileId) throws IOException;

    List<TrashOperationView> trashOperations();

    RestoredTask restoreTaskFromTrash(Long id) throws IOException;

    List<RestoredTask> restoreDeletedTasks(Set<Long> ids) throws IOException;

    int undoTaskRestores(Set<Long> activityIds) throws IOException;

    int purgeSelectedDeletedTasks(Set<Long> ids) throws IOException;

    int resetPermanentlyDeletedCount();

    record DeletedTaskSummary(Long id, String name, LocalDateTime deletedAt, String category, String status, String statusLabel) {}

    record TrashMetrics(int deletedLast30Days, int restoredLast30Days, int permanentlyDeleted) {}

    record TrashOperationView(String action, int count, LocalDateTime occurredAt) {}

    record RestoredTask(Long taskId, String taskName, Long activityId) {}

    record DeletedTaskPreviewView(Long categoryId, LocalDateTime createdAt, LocalDateTime lastCompleted, Object modelPayload) {}

    record TrashDownload(String name, InputStream stream) {}
}
