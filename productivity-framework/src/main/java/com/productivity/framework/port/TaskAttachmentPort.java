package com.productivity.framework.port;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.ui.Model;
import org.springframework.web.multipart.MultipartFile;

/**
 * Collaboration port allowing {@code productivity-task} to coordinate task-level attachments
 * and reference links without depending on {@code productivity-attachment}.
 */
public interface TaskAttachmentPort {
    void validateLink(String label, String url);

    void validateUploadSizes(Collection<MultipartFile> files);

    List<Long> taskLevelAttachmentIds(Long taskId);

    default List<Long> taskLevelAttachmentIds(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts) {
        return taskLevelAttachmentIds(taskId);
    }

    List<SavedLinkInfo> taskLevelLinks(Long taskId);

    default List<SavedLinkInfo> taskLevelLinks(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts) {
        return taskLevelLinks(taskId);
    }

    void storeTaskAttachment(Long taskId, MultipartFile file) throws IOException;

    void storeTaskAttachment(Long taskId, Integer iterationNumber, MultipartFile file) throws IOException;

    void storeCompletionAttachment(Long taskId, MultipartFile file) throws IOException;

    default void storeCompletionAttachment(Long taskId, Integer iterationNumber, MultipartFile file) throws IOException {
        storeCompletionAttachment(taskId, file);
    }

    void validateUploadSize(MultipartFile file);

    void addTaskLink(Long taskId, String label, String url);

    void addTaskLink(Long taskId, Integer iterationNumber, String label, String url);

    void editTaskLink(Long taskId, Long linkId, String label, String url);

    void deleteTaskAttachment(Long taskId, Long attachmentId) throws IOException;

    void deleteTaskLink(Long taskId, Long linkId);

    void populateTaskFormModel(Long taskId, Model model);

    default void populateTaskFormModel(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts, Model model) {
        populateTaskFormModel(taskId, model);
    }

    void populateTaskDetailModel(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts, Model model);

    default void populateTaskDetailModel(Long taskId, int currentIteration, int selectedIteration,
                                         Map<Integer, LocalDateTime> iterationStarts, Model model) {
        populateTaskDetailModel(taskId, currentIteration, iterationStarts, model);
    }

    void deleteIterationResources(Long taskId, int deletedIteration, int currentIteration, Map<Integer, LocalDateTime> iterationStarts)
            throws IOException;

    record SavedLinkInfo(Long id, String label, String url) {}
}
