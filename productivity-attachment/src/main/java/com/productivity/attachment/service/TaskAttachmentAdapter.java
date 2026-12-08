package com.productivity.attachment.service;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.framework.port.TaskAttachmentExportPort;
import com.productivity.framework.port.TaskAttachmentPort;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.multipart.MultipartFile;

/**
 * Adapter bridging {@link AttachmentService} and batched attachment repositories to framework ports.
 */
@Service
@Transactional(readOnly = true)
public class TaskAttachmentAdapter implements TaskAttachmentPort, TaskAttachmentExportPort {
    private final AttachmentService attachments;
    private final AttachmentRepository attachmentRepository;
    private final ReferenceLinkRepository linkRepository;

    public TaskAttachmentAdapter(
            AttachmentService attachments,
            AttachmentRepository attachmentRepository,
            ReferenceLinkRepository linkRepository) {
        this.attachments = attachments;
        this.attachmentRepository = attachmentRepository;
        this.linkRepository = linkRepository;
    }

    @Override
    public void validateLink(String label, String url) {
        attachments.validateLink(label, url);
    }

    @Override
    public void validateUploadSizes(Collection<MultipartFile> files) {
        attachments.validateUploadSizes(files);
    }

    @Override
    public void validateUploadSize(MultipartFile file) {
        attachments.validateUploadSize(file);
    }

    @Override
    public List<Long> taskLevelAttachmentIds(Long taskId) {
        return attachments.filesForTask(taskId).stream().map(Attachment::getId).toList();
    }

    @Override
    public List<SavedLinkInfo> taskLevelLinks(Long taskId) {
        return attachments.linksForTask(taskId).stream()
                .map(link -> new SavedLinkInfo(link.getId(), link.getLabel(), link.getUrl()))
                .toList();
    }

    @Override
    @Transactional
    public void storeTaskAttachment(Long taskId, MultipartFile file) throws IOException {
        attachments.store(taskId, file);
    }

    @Override
    @Transactional
    public void storeCompletionAttachment(Long taskId, MultipartFile file) throws IOException {
        attachments.storeCompletionAttachment(taskId, file);
    }

    @Override
    @Transactional
    public void addTaskLink(Long taskId, String label, String url) {
        attachments.addLink(taskId, label, url);
    }

    @Override
    @Transactional
    public void editTaskLink(Long taskId, Long linkId, String label, String url) {
        attachments.editLink(taskId, linkId, label, url);
    }

    @Override
    @Transactional
    public void deleteTaskAttachment(Long taskId, Long attachmentId) throws IOException {
        attachments.deleteFile(taskId, attachmentId);
    }

    @Override
    @Transactional
    public void deleteTaskLink(Long taskId, Long linkId) {
        attachments.deleteLink(taskId, linkId);
    }

    @Override
    public void populateTaskFormModel(Long taskId, Model model) {
        model.addAttribute("savedFiles", taskId == null ? List.of() : attachments.filesForTask(taskId));
        model.addAttribute("savedLinks", taskId == null ? List.of() : attachments.linksForTask(taskId));
    }

    @Override
    public void populateTaskDetailModel(Long taskId, Model model) {
        model.addAttribute("files", attachments.filesForTask(taskId));
        model.addAttribute("links", attachments.linksForTask(taskId));
    }

    @Override
    public Map<Long, List<AttachmentItem>> attachmentsByTaskIds(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Map.of();
        }
        return attachmentRepository.findByTaskIdInOrderByCreatedAtDesc(taskIds).stream()
                .map(item -> new AttachmentItem(
                        item.getId(), item.getTaskId(), item.getProgressUpdateId(),
                        item.getOriginalName(), item.getContentType(), item.getSizeBytes(),
                        item.getCreatedAt(), item.getUpdatedAt()))
                .collect(Collectors.groupingBy(AttachmentItem::taskId, LinkedHashMap::new, Collectors.toList()));
    }

    @Override
    public Map<Long, List<LinkItem>> linksByTaskIds(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Map.of();
        }
        return linkRepository.findByTaskIdInOrderByCreatedAtDesc(taskIds).stream()
                .map(item -> new LinkItem(
                        item.getId(), item.getTaskId(), item.getProgressUpdateId(),
                        item.getLabel(), item.getUrl(),
                        item.getCreatedAt(), item.getUpdatedAt()))
                .collect(Collectors.groupingBy(LinkItem::taskId, LinkedHashMap::new, Collectors.toList()));
    }
}
