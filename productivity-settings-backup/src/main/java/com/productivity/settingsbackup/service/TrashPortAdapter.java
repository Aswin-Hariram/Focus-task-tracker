package com.productivity.settingsbackup.service;

import com.productivity.framework.port.TaskTrashPort;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Adapter bridging {@link BackupService} trash lifecycle methods to {@link TaskTrashPort}.
 */
@Service
public class TrashPortAdapter implements TaskTrashPort {
    private final BackupService backups;

    public TrashPortAdapter(BackupService backups) {
        this.backups = backups;
    }

    @Override
    public String deleteTask(Long id) throws IOException {
        return backups.deleteTask(id);
    }

    @Override
    public RestoredTask undoTaskDeletion(Long id) throws IOException {
        var task = backups.undoTaskDeletion(id);
        return task == null ? null : new RestoredTask(task.getId(), task.getName(), null);
    }

    @Override
    public List<DeletedTaskSummary> deletedTasks() {
        return backups.deletedTasks().stream()
                .map(entry -> new DeletedTaskSummary(
                        entry.id(), entry.name(), entry.deletedAt(),
                        entry.category(), entry.status(), entry.statusLabel()))
                .toList();
    }

    @Override
    public List<HistoricalBoardCard> historicalBoardCards(java.time.LocalDateTime cutoff) {
        return backups.historicalBoardCards(cutoff);
    }

    @Override
    public TrashMetrics trashMetrics() {
        var metrics = backups.trashMetrics();
        return new TrashMetrics(metrics.deletedLast30Days(), metrics.restoredLast30Days(), metrics.permanentlyDeleted());
    }

    @Override
    public DeletedTaskPreviewView previewDeletedTask(Long id) throws IOException {
        var preview = backups.previewDeletedTask(id);
        if (preview == null) return null;
        return new DeletedTaskPreviewView(
                preview.task().categoryId(),
                preview.task().createdAt(),
                preview.lastCompleted(),
                preview);
    }

    @Override
    public TrashDownload deletedAttachment(Long deletedTaskId, Long fileId) throws IOException {
        var dl = backups.deletedAttachment(deletedTaskId, fileId);
        return dl == null ? null : new TrashDownload(dl.name(), dl.stream());
    }

    @Override
    public List<TrashOperationView> trashOperations() {
        return backups.trashOperations().stream()
                .map(op -> new TrashOperationView(op.action(), op.count(), op.occurredAt()))
                .toList();
    }

    @Override
    public RestoredTask restoreTaskFromTrash(Long id) throws IOException {
        return toPort(backups.restoreTaskFromTrash(id));
    }

    @Override
    public List<RestoredTask> restoreDeletedTasks(Set<Long> ids) throws IOException {
        return backups.restoreDeletedTasks(ids).stream().map(TrashPortAdapter::toPort).toList();
    }

    @Override
    public int undoTaskRestores(Set<Long> activityIds) throws IOException {
        return backups.undoTaskRestores(activityIds);
    }

    @Override
    public int purgeSelectedDeletedTasks(Set<Long> ids) throws IOException {
        return backups.purgeSelectedDeletedTasks(ids);
    }

    @Override
    public int resetPermanentlyDeletedCount() {
        return backups.resetPermanentlyDeletedCount();
    }

    private static RestoredTask toPort(BackupService.RestoredTask restored) {
        if (restored == null) return null;
        return new RestoredTask(restored.task().getId(), restored.task().getName(), restored.activityId());
    }
}
