package com.productivity.attachment.service;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.framework.port.TaskAttachmentExportPort;
import com.productivity.framework.port.TaskAttachmentPort;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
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
    public List<Long> taskLevelAttachmentIds(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts) {
        return attachments.filesForTask(taskId).stream()
                .filter(file -> resolveIteration(file.getIterationNumber(), file.getCreatedAt(), currentIteration, iterationStarts) == currentIteration)
                .map(Attachment::getId)
                .toList();
    }

    @Override
    public List<SavedLinkInfo> taskLevelLinks(Long taskId) {
        return attachments.linksForTask(taskId).stream()
                .map(link -> new SavedLinkInfo(link.getId(), link.getLabel(), link.getUrl()))
                .toList();
    }

    @Override
    public List<SavedLinkInfo> taskLevelLinks(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts) {
        return attachments.linksForTask(taskId).stream()
                .filter(link -> resolveIteration(link.getIterationNumber(), link.getCreatedAt(), currentIteration, iterationStarts) == currentIteration)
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
    public void storeTaskAttachment(Long taskId, Integer iterationNumber, MultipartFile file) throws IOException {
        attachments.storeTaskAttachment(taskId, iterationNumber, file);
    }

    @Override
    @Transactional
    public void storeCompletionAttachment(Long taskId, MultipartFile file) throws IOException {
        attachments.storeCompletionAttachment(taskId, file);
    }

    @Override
    @Transactional
    public void storeCompletionAttachment(Long taskId, Integer iterationNumber, MultipartFile file) throws IOException {
        attachments.storeCompletionAttachment(taskId, iterationNumber, file);
    }

    @Override
    @Transactional
    public void addTaskLink(Long taskId, String label, String url) {
        attachments.addLink(taskId, label, url);
    }

    @Override
    @Transactional
    public void addTaskLink(Long taskId, Integer iterationNumber, String label, String url) {
        attachments.addLink(taskId, iterationNumber, label, url);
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
    public void populateTaskFormModel(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts,
                                      Model model) {
        if (taskId == null) {
            model.addAttribute("savedFiles", List.of());
            model.addAttribute("savedLinks", List.of());
            return;
        }
        List<Attachment> currentFiles = new ArrayList<>();
        Map<Integer, List<Attachment>> previousFiles = new TreeMap<>();
        partitionByIteration(attachments.filesForTask(taskId), Attachment::getIterationNumber, Attachment::getCreatedAt,
                currentIteration, iterationStarts, currentFiles, previousFiles);

        List<ReferenceLink> currentLinks = new ArrayList<>();
        Map<Integer, List<ReferenceLink>> previousLinks = new TreeMap<>();
        partitionByIteration(attachments.linksForTask(taskId), ReferenceLink::getIterationNumber, ReferenceLink::getCreatedAt,
                currentIteration, iterationStarts, currentLinks, previousLinks);

        model.addAttribute("savedFiles", currentFiles);
        model.addAttribute("savedLinks", currentLinks);
    }

    @Override
    public void populateTaskDetailModel(Long taskId, int currentIteration, Map<Integer, LocalDateTime> iterationStarts,
                                        Model model) {
        populateTaskDetailModel(taskId, currentIteration, currentIteration, iterationStarts, model);
    }

    @Override
    public void populateTaskDetailModel(Long taskId, int currentIteration, int selectedIteration,
                                        Map<Integer, LocalDateTime> iterationStarts, Model model) {
        List<Attachment> currentFiles = new ArrayList<>();
        Map<Integer, List<Attachment>> previousFiles = new TreeMap<>();
        partitionByIteration(attachments.filesForTask(taskId), Attachment::getIterationNumber, Attachment::getCreatedAt,
                currentIteration, iterationStarts, currentFiles, previousFiles);

        List<ReferenceLink> currentLinks = new ArrayList<>();
        Map<Integer, List<ReferenceLink>> previousLinks = new TreeMap<>();
        partitionByIteration(attachments.linksForTask(taskId), ReferenceLink::getIterationNumber, ReferenceLink::getCreatedAt,
                currentIteration, iterationStarts, currentLinks, previousLinks);

        int resolvedSelected = Math.max(1, Math.min(selectedIteration, currentIteration));
        List<Attachment> viewedFiles = resolvedSelected == currentIteration
                ? currentFiles
                : previousFiles.getOrDefault(resolvedSelected, List.of());
        List<ReferenceLink> viewedLinks = resolvedSelected == currentIteration
                ? currentLinks
                : previousLinks.getOrDefault(resolvedSelected, List.of());

        model.addAttribute("files", currentFiles);
        model.addAttribute("previousIterationFiles", previousFiles);
        model.addAttribute("links", currentLinks);
        model.addAttribute("previousIterationLinks", previousLinks);
        model.addAttribute("viewedFiles", viewedFiles);
        model.addAttribute("viewedLinks", viewedLinks);
    }

    @Override
    @Transactional
    public void deleteIterationResources(Long taskId, int deletedIteration, int currentIteration,
                                         Map<Integer, LocalDateTime> iterationStarts) throws IOException {
        for (Attachment file : new ArrayList<>(attachments.filesForTask(taskId))) {
            int resolved = resolveIteration(file.getIterationNumber(), file.getCreatedAt(), currentIteration, iterationStarts);
            if (resolved == deletedIteration) {
                attachments.deleteFile(taskId, file.getId());
            } else if (resolved > deletedIteration) {
                file.setIterationNumber(resolved - 1);
                attachmentRepository.save(file);
            }
        }
        for (ReferenceLink link : new ArrayList<>(attachments.linksForTask(taskId))) {
            int resolved = resolveIteration(link.getIterationNumber(), link.getCreatedAt(), currentIteration, iterationStarts);
            if (resolved == deletedIteration) {
                attachments.deleteLink(taskId, link.getId());
            } else if (resolved > deletedIteration) {
                link.setIterationNumber(resolved - 1);
                linkRepository.save(link);
            }
        }
    }

    private <T> void partitionByIteration(List<T> items, Function<T, Integer> explicitIterationFn,
                                          Function<T, LocalDateTime> createdAtFn, int currentIteration,
                                          Map<Integer, LocalDateTime> iterationStarts,
                                          List<T> current, Map<Integer, List<T>> previous) {
        for (T item : items) {
            int iteration = resolveIteration(explicitIterationFn.apply(item), createdAtFn.apply(item),
                    currentIteration, iterationStarts);
            if (iteration < currentIteration) {
                previous.computeIfAbsent(iteration, unused -> new ArrayList<>()).add(item);
            } else {
                current.add(item);
            }
        }
    }

    private int resolveIteration(Integer explicit, LocalDateTime createdAt, int currentIteration,
                                 Map<Integer, LocalDateTime> iterationStarts) {
        if (explicit != null && explicit >= 1) {
            return Math.min(explicit, currentIteration);
        }
        if (createdAt != null && iterationStarts != null && !iterationStarts.isEmpty()) {
            return iterationStarts.entrySet().stream()
                    .filter(entry -> !createdAt.isBefore(entry.getValue()))
                    .mapToInt(Map.Entry::getKey)
                    .max().orElse(1);
        }
        return currentIteration;
    }

    @Override
    public Map<Long, List<AttachmentItem>> attachmentsByTaskIds(Collection<Long> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return Map.of();
        }
        return attachmentRepository.findByTaskIdInOrderByCreatedAtDesc(taskIds).stream()
                .map(item -> new AttachmentItem(
                        item.getId(), item.getTaskId(), item.getProgressUpdateId(),
                        item.getIterationNumber(),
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
                        item.getIterationNumber(),
                        item.getLabel(), item.getUrl(),
                        item.getCreatedAt(), item.getUpdatedAt()))
                .collect(Collectors.groupingBy(LinkItem::taskId, LinkedHashMap::new, Collectors.toList()));
    }
}
