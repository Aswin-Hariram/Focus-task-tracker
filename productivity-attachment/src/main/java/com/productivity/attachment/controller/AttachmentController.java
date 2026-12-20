package com.productivity.attachment.controller;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.framework.port.TaskContextPort;
import com.productivity.framework.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/tasks")
public class AttachmentController {
    private final AttachmentService attachments;
    @Autowired(required = false)
    private TaskContextPort taskContext;
    @Autowired(required = false)
    private TransactionTemplate transactionTemplate;

    public AttachmentController(AttachmentService attachments) {
        this.attachments = attachments;
    }

    private Integer resolveTaskIteration(Long taskId) {
        if (taskContext == null) {
            return null;
        }
        return taskContext.currentIteration(taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found"));
    }

    @PostMapping("/{id}/attachments")
    public Object upload(@PathVariable Long id,
                         @RequestParam(required = false) List<MultipartFile> files,
                         @RequestParam(required = false) List<MultipartFile> file,
                         HttpServletRequest request,
                         RedirectAttributes redirect) {
        List<MultipartFile> allFiles = new ArrayList<>();
        if (request instanceof MultipartHttpServletRequest multipartRequest) {
            multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
        } else {
            if (files != null) allFiles.addAll(files);
            if (file != null) allFiles.addAll(file);
        }
        boolean ajax = "XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"));
        int count = 0;
        try {
            attachments.validateUploadSizes(allFiles);
            count = storeAttachmentsAtomically(id, allFiles);
            if (ajax) {
                if (count == 0) {
                    return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Choose a file to upload"));
                }
                String target = SecurityUtils.sanitizeTaskTimelineRedirect(request.getParameter("redirectUrl"), id, null);
                if (target != null) {
                    return ResponseEntity.ok(Map.of("success", true, "redirectUrl", target));
                }
                return ResponseEntity.ok(Map.of("success", true));
            }
            if (count > 0) {
                redirect.addFlashAttribute("success", count == 1 ? "Attachment uploaded" : count + " attachments uploaded");
            }
        } catch (IOException | IllegalArgumentException ex) {
            String error = ex.getMessage() == null ? "Could not save the files." : ex.getMessage();
            if (ajax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", error));
            }
            redirect.addFlashAttribute("error", error);
        }
        return timelineRedirect(request, id, "/tasks/" + id);
    }

    private int storeAttachmentsAtomically(Long taskId, List<MultipartFile> files) throws IOException {
        if (transactionTemplate == null) {
            Integer iterationNumber = resolveTaskIteration(taskId);
            int saved = 0;
            for (MultipartFile f : files) {
                if (f != null && !f.isEmpty()) {
                    attachments.storeTaskAttachment(taskId, iterationNumber, f);
                    saved++;
                }
            }
            return saved;
        }
        try {
            Integer result = transactionTemplate.execute(txStatus -> {
                try {
                    Integer iterationNumber = taskContext == null ? null : taskContext.lockCurrentIteration(taskId);
                    int saved = 0;
                    for (MultipartFile f : files) {
                        if (f != null && !f.isEmpty()) {
                            attachments.storeTaskAttachment(taskId, iterationNumber, f);
                            saved++;
                        }
                    }
                    return saved;
                } catch (IOException ex) {
                    txStatus.setRollbackOnly();
                    throw new java.io.UncheckedIOException(ex);
                } catch (IllegalArgumentException ex) {
                    txStatus.setRollbackOnly();
                    throw ex;
                }
            });
            return result != null ? result : 0;
        } catch (java.io.UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    @GetMapping("/{taskId}/attachments/{attachmentId}")
    public ResponseEntity<Resource> download(@PathVariable Long taskId,
                                             @PathVariable Long attachmentId,
                                             @RequestParam(defaultValue = "false") boolean preview) throws IOException {
        Attachment attachment = attachments.get(attachmentId);
        if (!attachment.getTaskId().equals(taskId)) {
            throw new IllegalArgumentException("Attachment does not belong to this task");
        }
        String safeFilename = SecurityUtils.sanitizeFilename(attachment.getOriginalName());
        String previewType = preview ? attachment.getPreviewContentType() : null;
        ContentDisposition.Builder disposition = previewType != null
                ? ContentDisposition.inline()
                : ContentDisposition.attachment();
        String responseType = previewType == null ? attachment.getContentType() : previewType;
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(responseType))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(safeFilename).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate")
                .body(attachments.load(attachment));
    }

    @PostMapping("/{taskId}/attachments/{attachmentId}/rename")
    public String renameAttachment(@PathVariable Long taskId,
                                   @PathVariable Long attachmentId,
                                   @RequestParam String name,
                                   HttpServletRequest request,
                                   RedirectAttributes redirect) {
        try {
            attachments.renameFile(taskId, attachmentId, name);
            redirect.addFlashAttribute("success", "File renamed");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId);
    }

    @PostMapping("/{taskId}/attachments/{attachmentId}/delete")
    public String deleteAttachment(@PathVariable Long taskId,
                                   @PathVariable Long attachmentId,
                                   HttpServletRequest request,
                                   RedirectAttributes redirect) {
        try {
            attachments.deleteFile(taskId, attachmentId);
            redirect.addFlashAttribute("success", "Attachment deleted");
        } catch (IOException | IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId);
    }

    @PostMapping("/{id}/links")
    public String addLink(@PathVariable Long id,
                          @RequestParam String label,
                          @RequestParam String url,
                          HttpServletRequest request,
                          RedirectAttributes redirect) {
        try {
            if (transactionTemplate == null) {
                attachments.addLink(id, resolveTaskIteration(id), label, url);
            } else {
                transactionTemplate.executeWithoutResult(transaction -> {
                    Integer iteration = taskContext == null ? null : taskContext.lockCurrentIteration(id);
                    attachments.addLink(id, iteration, label, url);
                });
            }
            redirect.addFlashAttribute("success", "Reference link added");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, id, "/tasks/" + id + "#taskResourceLinksTitle");
    }

    @PostMapping("/{taskId}/links/{linkId}/edit")
    public String editLink(@PathVariable Long taskId,
                           @PathVariable Long linkId,
                           @RequestParam String label,
                           @RequestParam String url,
                           HttpServletRequest request,
                           RedirectAttributes redirect) {
        try {
            attachments.editLink(taskId, linkId, label, url);
            redirect.addFlashAttribute("success", "Reference link updated");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId + "#taskResourceLinksTitle");
    }

    @PostMapping("/{taskId}/links/{linkId}/delete")
    public String deleteLink(@PathVariable Long taskId,
                             @PathVariable Long linkId,
                             HttpServletRequest request,
                             RedirectAttributes redirect) {
        try {
            attachments.deleteLink(taskId, linkId);
            redirect.addFlashAttribute("success", "Reference link deleted");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId + "#taskResourceLinksTitle");
    }

    private static String timelineRedirect(HttpServletRequest request, Long taskId, String fallback) {
        return "redirect:" + SecurityUtils.sanitizeTaskTimelineRedirect(request.getParameter("redirectUrl"), taskId, fallback);
    }
}
