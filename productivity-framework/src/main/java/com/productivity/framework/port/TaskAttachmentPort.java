package com.productivity.framework.port;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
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

    List<SavedLinkInfo> taskLevelLinks(Long taskId);

    void storeTaskAttachment(Long taskId, MultipartFile file) throws IOException;

    void storeCompletionAttachment(Long taskId, MultipartFile file) throws IOException;

    void validateUploadSize(MultipartFile file);

    void addTaskLink(Long taskId, String label, String url);

    void editTaskLink(Long taskId, Long linkId, String label, String url);

    void deleteTaskAttachment(Long taskId, Long attachmentId) throws IOException;

    void deleteTaskLink(Long taskId, Long linkId);

    void populateTaskFormModel(Long taskId, Model model);

    void populateTaskDetailModel(Long taskId, Model model);

    record SavedLinkInfo(Long id, String label, String url) {}
}
