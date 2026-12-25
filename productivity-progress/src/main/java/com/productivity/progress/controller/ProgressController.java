package com.productivity.progress.controller;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.framework.security.SecurityUtils;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.service.ProgressService;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.service.TaskService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.WebUtils;

@Controller
@RequestMapping("/tasks")
public class ProgressController {
    private final TaskService tasks;
    private final ProgressService progress;
    private final AttachmentService attachments;
    private final TaskActivityRepository activity;
    private final com.productivity.framework.port.TaskTimelinePort taskTimeline;
    private final com.productivity.framework.port.TaskAttachmentPort taskAttachments;

    public ProgressController(
            TaskService tasks,
            ProgressService progress,
            AttachmentService attachments,
            TaskActivityRepository activity,
            com.productivity.framework.port.TaskTimelinePort taskTimeline,
            com.productivity.framework.port.TaskAttachmentPort taskAttachments) {
        this.tasks = tasks;
        this.progress = progress;
        this.attachments = attachments;
        this.activity = activity;
        this.taskTimeline = taskTimeline;
        this.taskAttachments = taskAttachments;
    }

    @ExceptionHandler(TaskService.BoardMoveRejectedException.class)
    public ResponseEntity<Map<String, Object>> boardMoveRejected(TaskService.BoardMoveRejectedException exception) {
        return ResponseEntity.badRequest().body(Map.of("success", false, "error", exception.getMessage()));
    }

    @GetMapping("/{id}/progress/latest")
    public ResponseEntity<Map<String, String>> latestUpdate(@PathVariable Long id) {
        tasks.get(id);
        var statusDate = activity.findFirstByTaskIdAndActionInOrderByOccurredAtDesc(id,
                List.of(Action.STATUS_CHANGED, Action.COMPLETED)).map(TaskActivity::getOccurredAt);
        var latest = Stream.concat(Stream.concat(progress.latestRecordedAt(id).stream(), statusDate.stream()),
                        tasks.timeLogsForTask(id).stream().map(TaskTimeLog::getEndedAt))
                .max(LocalDateTime::compareTo);
        return ResponseEntity.ok(latest.map(date -> Map.of("recordedAt", date.toString())).orElseGet(Map::of));
    }

    @GetMapping("/{id}/progress/iteration-removal")
    @Transactional(readOnly = true)
    public ResponseEntity<com.productivity.framework.port.TaskTimelinePort.IterationImpact> previewIterationRemoval(@PathVariable Long id,
                                                                            @RequestParam int retainThrough,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime cutoff) {
        Task task = tasks.get(id);
        if (retainThrough < 1 || retainThrough >= task.getIteration()) {
            throw new TaskService.BoardMoveRejectedException("The task iterations changed. Refresh the board and try again.");
        }
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(taskTimeline.previewIterationRemoval(id, retainThrough, false, cutoff));
    }

    private Long archiveIterationResources(Task task, int retainThrough, TaskStatus retainedStatus) {
        Long id = task.getId();
        int latest = task.getIteration();
        var starts = tasks.attachmentIterationStartMap(id);
        var updates = progress.forTask(id).stream().filter(update -> update.getIteration() > retainThrough).toList();
        var updatesById = updates.stream().collect(java.util.stream.Collectors.toMap(ProgressUpdate::getId, ProgressUpdate::getIteration));
        var files = attachments.allFilesForTask(id);
        var links = attachments.findAllLinksForTask(id);
        Task archive = tasks.archiveNewerIterations(id, retainThrough, retainedStatus);
        for (ProgressUpdate update : updates) {
            update.setIteration(update.getIteration() - retainThrough);
            update.setTask(archive);
        }
        for (Attachment file : files) {
            int owner = file.getProgressUpdateId() != null
                    ? updatesById.getOrDefault(file.getProgressUpdateId(), 0)
                    : resourceIteration(file.getIterationNumber(), file.getCreatedAt(), latest, starts);
            if (owner > retainThrough) {
                file.setTaskId(archive.getId());
                file.setIterationNumber(owner - retainThrough);
            }
        }
        for (ReferenceLink link : links) {
            int owner = link.getProgressUpdateId() != null
                    ? updatesById.getOrDefault(link.getProgressUpdateId(), 0)
                    : resourceIteration(link.getIterationNumber(), link.getCreatedAt(), latest, starts);
            if (owner > retainThrough) {
                link.setTaskId(archive.getId());
                link.setIterationNumber(owner - retainThrough);
            }
        }
        return archive.getId();
    }

    private int resourceIteration(Integer explicit, LocalDateTime addedAt, int current, Map<Integer, LocalDateTime> starts) {
        if (explicit != null && explicit >= 1) return Math.min(explicit, current);
        if (addedAt == null || starts.isEmpty()) return current;
        return starts.entrySet().stream().filter(entry -> !addedAt.isBefore(entry.getValue()))
                .mapToInt(Map.Entry::getKey).max().orElse(1);
    }

    @Transactional
    @PostMapping("/{id}/progress")
    public Object addProgress(@PathVariable Long id,
                              @ModelAttribute("progressForm") ProgressUpdate update,
                              BindingResult result,
                              @RequestParam(required = false) TaskStatus status,
                              @RequestParam(required = false) TaskStatus expectedStatus,
                              @RequestParam(required = false) TaskService.CompletionTransition completionTransition,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) java.time.LocalTime boardAsOf,
                              @RequestParam(required = false) String iterationRemovalRevision,
                              @RequestParam(defaultValue = "false") boolean archiveNewerIterations,
                              @RequestParam(required = false) Integer expectedLatestIteration,
                              @RequestParam(required = false) Integer expectedBoardIteration,
                              @RequestParam(required = false) Long boardCategory,
                              @RequestParam(required = false) Long before,
                              @RequestParam(required = false) Long after,
                              @RequestParam(required = false) List<MultipartFile> files,
                              @RequestParam(required = false) List<MultipartFile> file,
                              @RequestParam(required = false) List<String> linkUrls,
                              @RequestParam(required = false) List<String> linkLabels,
                              @RequestParam(required = false) String linkUrl,
                              @RequestParam(required = false) String linkLabel,
                              @RequestParam(required = false) String redirectUrl,
                              HttpServletRequest request,
                              RedirectAttributes redirect) {
        String accept = request != null ? request.getHeader("Accept") : null;
        String requestedWith = request != null ? request.getHeader("X-Requested-With") : null;
        boolean isAjax = "XMLHttpRequest".equalsIgnoreCase(requestedWith) || (accept != null && accept.contains("application/json"));

        Task locked = date != null && status != null ? tasks.lockForBoardEdit(id, date, status, boardCategory) : tasks.lockForTimelineEdit(id);
        boolean pastBoardAction = date != null && date.isBefore(LocalDate.now());
        TaskStatus sourceStatus = pastBoardAction ? tasks.forBoard(date, boardAsOf).stream()
                .filter(task -> task.getId().equals(id)).map(Task::getStatus).findFirst().orElse(null)
                : locked.getStatus();
        if (pastBoardAction && status == null) {
            Task card = tasks.forBoard(date, boardAsOf).stream().filter(task -> task.getId().equals(id))
                    .findFirst().orElse(null);
            if (card == null || locked.isArchived() || recordedAt == null || !recordedAt.toLocalDate().equals(date)) {
                throw new TaskService.BoardMoveRejectedException("Choose a time on the selected board day for this progress update.");
            }
            int noteIteration = tasks.iterationStartMap(id).entrySet().stream()
                    .filter(entry -> !entry.getValue().isAfter(recordedAt)).mapToInt(Map.Entry::getKey).max().orElse(1);
            if (noteIteration != card.getIteration()) {
                throw new TaskService.BoardMoveRejectedException("Choose a time within the iteration displayed on the board.");
            }
        }
        if (expectedStatus != null && (status == null || sourceStatus != expectedStatus
                || (date == null && completionTransition == null))) {
            throw new TaskService.BoardMoveRejectedException("The task status changed. Refresh the page and try again.");
        }
        if (completionTransition != null && (expectedStatus == null || status == null
                || (pastBoardAction ? !expectedStatus.isBackwardBoardMoveTo(status)
                    : completionTransition == TaskService.CompletionTransition.REOPEN
                    ? expectedStatus != TaskStatus.COMPLETED || status == TaskStatus.COMPLETED
                    : !expectedStatus.isBackwardBoardMoveTo(status)
                            || (date == null && expectedStatus.getBoardColumn() != TaskStatus.COMPLETED)))) {
            throw new TaskService.BoardMoveRejectedException("Choose a destination and a completion action.");
        }
        if (expectedStatus == TaskStatus.COMPLETED && status != expectedStatus && completionTransition == null) {
            throw new TaskService.BoardMoveRejectedException("Choose how to change the completed task.");
        }

        String description = update.getDescription();
        boolean hasDescription = description != null && !description.isBlank();
        if (!hasDescription) {
            if (locked.getStatus() == TaskStatus.COMPLETED && status != null && status != TaskStatus.COMPLETED
                    && completionTransition != TaskService.CompletionTransition.REMOVE_COMPLETION) {
                update.setDescription("Iteration " + (locked.getIteration() + 1) + " created");
            } else if (status == TaskStatus.IN_PROGRESS) {
                update.setDescription("Moved to In Progress");
            } else if (status == TaskStatus.YET_TO_START) {
                update.setDescription("Yet to apply");
            } else if (status == TaskStatus.COMPLETED) {
                update.setDescription("Completed");
            } else if (status == TaskStatus.BLOCKED) {
                update.setDescription("Blocked");
            } else if (status != null) {
                update.setDescription("Moved to " + status.getLabel());
            } else {
                update.setDescription("Progress update logged");
            }
        }

        int descriptionLimit = status == TaskStatus.COMPLETED ? 2000 : 3000;
        if (update.getDescription().length() > descriptionLimit) {
            String errorMsg = status == TaskStatus.COMPLETED
                    ? "Use 2,000 characters or fewer when completing a task."
                    : "Use 3,000 characters or fewer for a progress update.";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", errorMsg));
            }
            if (redirect != null) {
                redirect.addFlashAttribute("error", errorMsg);
            }
            if (redirectUrl != null && !redirectUrl.isBlank()) {
                return "redirect:" + progressReturnTarget(redirectUrl, "/tasks/" + id);
            }
            return "redirect:/tasks/" + id;
        }

        List<MultipartFile> allFiles = new ArrayList<>();
        if (request instanceof MultipartHttpServletRequest multipartRequest) {
            multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
        } else {
            if (files != null) allFiles.addAll(files);
            if (file != null) allFiles.addAll(file);
        }
        try {
            attachments.validateUploadSizes(allFiles);
        } catch (IllegalArgumentException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", ex.getMessage()));
            }
            if (redirect != null) {
                redirect.addFlashAttribute("error", ex.getMessage());
            }
            if (redirectUrl != null && !redirectUrl.isBlank()) {
                return "redirect:" + progressReturnTarget(redirectUrl, "/tasks/" + id);
            }
            return "redirect:/tasks/" + id;
        }

        Long createdArchive = null;
        if (archiveNewerIterations || expectedLatestIteration != null || expectedBoardIteration != null) {
            Task historical = pastBoardAction ? tasks.forBoard(date, boardAsOf).stream()
                    .filter(task -> task.getId().equals(id)).findFirst().orElse(null) : null;
            if (historical == null || completionTransition == null || expectedStatus == null
                    || recordedAt == null || !recordedAt.toLocalDate().equals(date)
                    || expectedBoardIteration == null || historical.getIteration() != expectedBoardIteration
                    || expectedLatestIteration == null || locked.getIteration() != expectedLatestIteration
                    || expectedBoardIteration >= expectedLatestIteration
                    || locked.getTimerStatus() != com.productivity.task.enums.TaskTimerStatus.STOPPED
                    || before != null || after != null) {
                throw new TaskService.BoardMoveRejectedException("The task or move changed. Refresh the board and confirm again.");
            }
            boolean crossesIteration = tasks.iterationStartMap(id).entrySet().stream()
                    .anyMatch(entry -> entry.getKey() > expectedBoardIteration && !entry.getValue().isAfter(recordedAt));
            if (crossesIteration) {
                throw new TaskService.BoardMoveRejectedException("Choose a time before the next iteration starts.");
            }
            if (!taskTimeline.previewIterationRemoval(id, expectedBoardIteration, false).revision().equals(iterationRemovalRevision)) {
                throw new TaskService.BoardMoveRejectedException("The task changed. Cancel this move, refresh the board, and review the updated archive or deletion preview.");
            }
            try {
                if (archiveNewerIterations) {
                    createdArchive = archiveIterationResources(locked, expectedBoardIteration, expectedStatus);
                } else {
                    for (int iteration = expectedLatestIteration; iteration > expectedBoardIteration; iteration--) {
                        tasks.deleteIteration(id, iteration, taskTimeline, taskAttachments);
                    }
                }
            } catch (IOException ex) {
                return mutationFailure(id, isAjax, redirect, "Could not remove later iterations: " + ex.getMessage());
            }
        }

        TaskActivity statusActivity = null;
        int originalIteration = locked.getIteration();
        if (status != null) {
            String note = status == TaskStatus.COMPLETED && hasDescription ? description : null;
            if (date != null) {
                statusActivity = tasks.placeOnBoard(id, date, status, before, after, completionTransition, note, recordedAt, boardAsOf, boardCategory);
            } else if (completionTransition == TaskService.CompletionTransition.REMOVE_COMPLETION) {
                tasks.restoreStatusBeforeCompletion(id, status);
            } else {
                statusActivity = tasks.updateStatus(id, status, note, recordedAt);
            }
        }

        if (pastBoardAction && completionTransition != null && recordedAt != null) {
            tasks.recordBoardRollback(id, completionTransition, recordedAt,
                    expectedBoardIteration == null ? null : expectedBoardIteration + 1, expectedLatestIteration, createdArchive);
        }

        if (locked.getIteration() > originalIteration && hasDescription) {
            tasks.updateDescription(id, description.strip());
        }

        boolean hasReminder = update.getReminder() != null && !update.getReminder().isBlank();
        boolean hasLinks = (linkUrl != null && !linkUrl.isBlank())
                || (linkUrls != null && linkUrls.stream().anyMatch(url -> url != null && !url.isBlank()));
        if (expectedStatus != null && !hasDescription && !hasReminder && !hasLinks
                && allFiles.stream().noneMatch(filePart -> filePart != null && !filePart.isEmpty())) {
            if (isAjax) return ResponseEntity.ok(boardProgressPayload(id, tasks.get(id), null));
            redirect.addFlashAttribute("success", "Task status updated");
            return "redirect:" + progressReturnTarget(redirectUrl, "/tasks/" + id);
        }

        update.setId(null);
        if (recordedAt != null) {
            update.setRecordedAt(recordedAt);
        }
        ProgressUpdate savedUpdate = progress.add(id, update);
        if (statusActivity != null) {
            statusActivity.setProgressUpdateId(savedUpdate.getId());
            activity.save(statusActivity);
        }

        for (MultipartFile f : allFiles) {
            if (f != null && !f.isEmpty()) {
                try {
                    attachments.storeProgressAttachment(id, savedUpdate.getId(), f);
                } catch (IOException | IllegalArgumentException ex) {
                    return mutationFailure(id, isAjax, redirect, "Error uploading file: " + ex.getMessage());
                }
            }
        }

        List<String> urls = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        if (linkUrls != null) {
            urls.addAll(linkUrls);
            if (linkLabels != null) {
                labels.addAll(linkLabels);
            }
        }
        if (linkUrl != null && !linkUrl.isBlank()) {
            urls.add(linkUrl);
            labels.add(linkLabel);
        }

        for (int i = 0; i < urls.size(); i++) {
            String u = urls.get(i);
            if (u != null && !u.isBlank()) {
                String lbl = (i < labels.size() && labels.get(i) != null && !labels.get(i).isBlank())
                        ? labels.get(i).trim()
                        : null;
                try {
                    attachments.addProgressLink(id, savedUpdate.getId(), lbl, u.trim());
                } catch (IllegalArgumentException ex) {
                    return mutationFailure(id, isAjax, redirect, "Error adding link: " + ex.getMessage());
                }
            }
        }

        if (isAjax) {
            return ResponseEntity.ok(boardProgressPayload(id, tasks.get(id), savedUpdate));
        }

        if (redirect != null) {
            redirect.addFlashAttribute("success", "Progress update added");
        }
        if (redirectUrl != null && !redirectUrl.isBlank()) {
            return "redirect:" + progressReturnTarget(redirectUrl, "/tasks/" + id);
        }
        return "redirect:/tasks/" + id;
    }

    @PostMapping("/{taskId}/progress/reminder")
    public String saveReminder(@PathVariable Long taskId, @RequestParam(required = false) Long progressId,
                               @RequestParam int iteration, @RequestParam String reminder,
                               HttpServletRequest request, RedirectAttributes redirect) {
        try {
            progress.saveReminder(taskId, progressId, iteration, reminder);
            redirect.addFlashAttribute("success", "Things to remember saved.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId + "#taskNotesTitle");
    }

    @Transactional
    @PostMapping("/{taskId}/progress/activity/{activityId}/edit")
    public Object editActivityProgress(@PathVariable Long taskId, @PathVariable Long activityId,
                                       @RequestParam String description, @RequestParam(required = false) String reminder,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                                       HttpServletRequest request, RedirectAttributes redirect) {
        var event = activity.findById(activityId)
                .filter(item -> taskId.equals(item.getTaskId())
                        && item.getAction() != Action.DELETED && item.getAction() != Action.RESTORED);
        if (event.isEmpty()) {
            boolean isAjax = isAjaxRequest(request);
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Task activity could not be found."));
            }
            redirect.addFlashAttribute("error", "Task activity could not be found.");
            return timelineRedirect(request, taskId, "/tasks/" + taskId);
        }
        return saveProgressEdit(taskId, event.get().getProgressUpdateId(), event.get(), description, reminder, recordedAt, request, redirect);
    }

    @Transactional
    @PostMapping("/{taskId}/progress/event/{action}/edit")
    public Object editUnrecordedProgress(@PathVariable Long taskId, @PathVariable Action action,
                                         @RequestParam String description, @RequestParam(required = false) String reminder,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                                         HttpServletRequest request, RedirectAttributes redirect) {
        Task task = tasks.get(taskId);
        LocalDateTime occurredAt = switch (action) {
            case CREATED -> task.getCreatedAt();
            case COMPLETED -> task.getCompletedAt();
            default -> null;
        };
        if (occurredAt == null) {
            boolean isAjax = isAjaxRequest(request);
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Task activity could not be found."));
            }
            redirect.addFlashAttribute("error", "Task activity could not be found.");
            return timelineRedirect(request, taskId, "/tasks/" + taskId);
        }
        TaskActivity event = activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                .filter(item -> item.getAction() == action && occurredAt.equals(item.getOccurredAt()))
                .findFirst().orElseGet(() -> new TaskActivity(taskId, task.getName(), task.getCategory().getId(),
                        task.getCategory().getName(), task.getCategory().getColor(), action, task.getStatus(), null,
                        occurredAt, action == Action.COMPLETED ? task.getCompletionNote() : null));
        return saveProgressEdit(taskId, event.getProgressUpdateId(), event, description, reminder, recordedAt, request, redirect);
    }

    @Transactional
    @PostMapping("/{taskId}/progress/{progressId}/edit")
    public Object editProgress(@PathVariable Long taskId, @PathVariable Long progressId,
                               @RequestParam String description, @RequestParam(required = false) String reminder,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                               HttpServletRequest request, RedirectAttributes redirect) {
        return saveProgressEdit(taskId, progressId, null, description, reminder, recordedAt, request, redirect);
    }

    public enum ResourceDisposition { MOVE, DELETE }

    @Transactional
    @PostMapping("/{taskId}/progress/{progressId}/delete")
    public Object deleteProgress(@PathVariable Long taskId, @PathVariable Long progressId,
                                 @RequestParam(defaultValue = "DELETE") ResourceDisposition resourceDisposition,
                                 HttpServletRequest request, RedirectAttributes redirect) {
        boolean isAjax = isAjaxRequest(request);
        ProgressUpdate existing = progress.requireBelongsToTask(progressId, taskId);
        if (resourceDisposition == ResourceDisposition.MOVE) {
            attachments.moveProgressResourcesToTask(progressId, existing.getIteration());
        } else {
            attachments.deleteAllForProgress(progressId);
        }
        progress.delete(taskId, progressId);
        if (isAjax) {
            return ResponseEntity.ok(Map.of("success", true, "message", "Progress update deleted", "progressId", progressId));
        }
        redirect.addFlashAttribute("success", "Progress update deleted");
        return timelineRedirect(request, taskId, "/tasks/" + taskId);
    }

    @PostMapping("/{taskId}/progress/{progressId}/attachments")
    public String uploadProgressAttachment(@PathVariable Long taskId, @PathVariable Long progressId,
                                           @RequestParam(required = false) List<MultipartFile> files,
                                           @RequestParam(required = false) List<MultipartFile> file,
                                           HttpServletRequest request,
                                           RedirectAttributes redirect) {
        try {
            progress.requireBelongsToTask(progressId, taskId);
            List<MultipartFile> allFiles = new ArrayList<>();
            if (request instanceof MultipartHttpServletRequest multipartRequest) {
                multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
            } else {
                if (files != null) allFiles.addAll(files);
                if (file != null) allFiles.addAll(file);
            }
            int count = 0;
            attachments.validateUploadSizes(allFiles);
            for (MultipartFile f : allFiles) {
                if (f != null && !f.isEmpty()) {
                    attachments.storeProgressAttachment(taskId, progressId, f);
                    count++;
                }
            }
            if (count > 0) {
                redirect.addFlashAttribute("success", count == 1 ? "Progress attachment uploaded" : count + " progress attachments uploaded");
            }
        } catch (IOException | IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/tasks/" + taskId;
    }

    private Object saveProgressEdit(Long taskId, Long progressId, TaskActivity event, String description,
                                    String reminder, LocalDateTime recordedAt, HttpServletRequest request, RedirectAttributes redirect) {
        boolean isAjax = isAjaxRequest(request);
        try {
            ProgressUpdate existing = progressId == null ? null : progress.requireBelongsToTask(progressId, taskId);
            if (existing != null) {
                if (event == null) {
                    Long updateId = progressId;
                    event = activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                            .filter(item -> updateId.equals(item.getProgressUpdateId()))
                            .findFirst().orElse(null);
                }
            }
            String confirmedCompletion = request.getParameter("confirmedCompletion");
            boolean movingInProgress = event != null && event.getAction() == Action.STATUS_CHANGED
                    && event.getStatus() == TaskStatus.IN_PROGRESS && recordedAt != null;
            Task reopening = null;
            if (movingInProgress) {
                Task task = tasks.lockForTimelineEdit(taskId);
                if (task.getStatus() == TaskStatus.COMPLETED && task.getCompletedAt() != null
                        && recordedAt.isAfter(task.getCompletedAt())) {
                    reopening = task;
                }
            }
            if (reopening != null && !reopening.getCompletedAt().toString().equals(confirmedCompletion)) {
                String message = "Confirm reopening this task as iteration " + (reopening.getIteration() + 1) + ".";
                return timelineEditConflict(message, taskId, isAjax, request, redirect);
            }
            if (reopening == null && confirmedCompletion != null && !confirmedCompletion.isBlank()) {
                return timelineEditConflict("The task changed. Review its timeline before saving again.", taskId, isAjax, request, redirect);
            }
            if (reopening != null) progressId = null;
            LocalDateTime progressTime = recordedAt != null || event == null ? recordedAt : event.getOccurredAt();
            List<ReferenceLink> savedLinks = progressId == null ? List.of() : attachments.linksForProgress(progressId);
            Map<Long, LinkInput> editedLinks = new LinkedHashMap<>();
            for (ReferenceLink link : savedLinks) {
                String url = request.getParameter("existingLinkUrl." + link.getId());
                if (url != null && request.getParameter("removeLink." + link.getId()) == null) {
                    String label = request.getParameter("existingLinkLabel." + link.getId());
                    attachments.validateLink(label, url);
                    editedLinks.put(link.getId(), new LinkInput(url, label));
                }
            }
            List<LinkInput> newLinks = new ArrayList<>();
            String[] urls = request.getParameterValues("linkUrls");
            String[] labels = request.getParameterValues("linkLabels");
            if (urls != null) {
                for (int i = 0; i < urls.length; i++) {
                    if (urls[i].isBlank()) continue;
                    String label = labels != null && i < labels.length ? labels[i] : null;
                    attachments.validateLink(label, urls[i]);
                    newLinks.add(new LinkInput(urls[i], label));
                }
            }

            var multipart = WebUtils.getNativeRequest(request, MultipartHttpServletRequest.class);
            if (multipart != null) {
                attachments.validateUploadSizes(multipart.getFiles("files"));
                multipart.getFileMap().forEach((paramName, uploaded) -> {
                    if (paramName.startsWith("replaceFile.")) {
                        attachments.validateUploadSize(uploaded);
                    }
                });
            }
            boolean hasNewFiles = multipart != null && multipart.getFiles("files").stream().anyMatch(file -> !file.isEmpty());
            boolean dateOnly = event != null && progressId == null && description.isBlank()
                    && (reminder == null || reminder.isBlank()) && newLinks.isEmpty() && !hasNewFiles;
            if (event != null && event.getAction() == Action.COMPLETED && reopening == null
                    && description != null && description.strip().length() > 2000) {
                throw new IllegalArgumentException("Completion note must be 2,000 characters or fewer.");
            }
            if (reopening != null) {
                event = reopenAt(reopening, recordedAt);
                if (!description.isBlank()) tasks.updateDescription(taskId, description.strip());
            } else if (event != null && recordedAt != null) {
                tasks.correctMilestoneDate(event, recordedAt);
                activity.save(event);
            }
            boolean completionNoteChanged = existing == null || !description.strip().equals(existing.getDescription());
            if (event != null && event.getAction() == Action.COMPLETED && reopening == null && completionNoteChanged
                    && (!dateOnly || !description.isBlank() || recordedAt == null)) {
                tasks.syncCompletionNoteFromTimeline(taskId, event.getOccurredAt(), description);
            }
            String successMessage = reopening == null ? "Progress update saved" : "Task reopened as iteration " + reopening.getIteration();
            if (dateOnly) {
                String message = reopening == null ? "Timeline date saved" : successMessage;
                if (isAjax) return ResponseEntity.ok(Map.of("success", true, "message", message));
                redirect.addFlashAttribute("success", message);
                return timelineRedirect(request, taskId, "/tasks/" + taskId);
            }

            if (progressId == null) {
                progressId = progress.addForActivity(taskId, progressTime, description, reminder).getId();
                if (event != null) {
                    event.setProgressUpdateId(progressId);
                    activity.save(event);
                }
            } else {
                String updatedReminder = reminder != null ? reminder : existing.getReminder();
                progress.edit(taskId, progressId, description, updatedReminder, recordedAt, event != null);
            }
            List<Attachment> savedFiles = attachments.filesForProgress(progressId);
            if (multipart != null) {
                for (MultipartFile file : multipart.getFiles("files")) {
                    if (!file.isEmpty()) attachments.storeProgressAttachment(taskId, progressId, file);
                }
                for (Attachment file : savedFiles) {
                    MultipartFile replacement = multipart.getFile("replaceFile." + file.getId());
                    if (replacement != null && !replacement.isEmpty()
                            && request.getParameter("removeFile." + file.getId()) == null) {
                        attachments.storeProgressAttachment(taskId, progressId, replacement);
                        attachments.deleteFile(taskId, file.getId());
                    }
                }
            }
            for (Attachment file : savedFiles) {
                if (request.getParameter("removeFile." + file.getId()) != null) {
                    attachments.deleteFile(taskId, file.getId());
                }
            }
            for (var entry : editedLinks.entrySet()) {
                LinkInput link = entry.getValue();
                attachments.editProgressLink(taskId, progressId, entry.getKey(), link.label(), link.url());
            }
            for (LinkInput link : newLinks) {
                attachments.addProgressLink(taskId, progressId, link.label(), link.url());
            }
            for (ReferenceLink link : savedLinks) {
                if (request.getParameter("removeLink." + link.getId()) != null) {
                    attachments.deleteLink(taskId, link.getId());
                }
            }
            if (isAjax) {
                return ResponseEntity.ok(Map.of("success", true, "message", successMessage, "progressId", progressId));
            }
            redirect.addFlashAttribute("success", successMessage);
        } catch (IOException | IllegalArgumentException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", ex.getMessage()));
            }
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId);
    }

    private TaskActivity reopenAt(Task task, LocalDateTime startedAt) {
        Long taskId = task.getId();
        LocalDateTime completedAt = task.getCompletedAt();
        boolean hasCompletion = activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                .anyMatch(event -> event.getAction() == Action.COMPLETED && completedAt.equals(event.getOccurredAt()));
        if (!hasCompletion) {
            activity.save(new TaskActivity(taskId, task.getName(), task.getCategory().getId(),
                    task.getCategory().getName(), task.getCategory().getColor(), Action.COMPLETED, TaskStatus.COMPLETED, null,
                    completedAt, task.getCompletionNote()));
        }
        return tasks.reopenFromTimeline(task, startedAt);
    }

    private Map<String, Object> boardProgressPayload(Long id, Task currentTask, ProgressUpdate savedUpdate) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", true);
        payload.put("taskId", id);
        payload.put("status", currentTask.getStatus().name());
        payload.put("statusLabel", currentTask.getStatus().getLabel());
        payload.put("iteration", currentTask.getIteration());
        payload.put("taskDescription", currentTask.getDescription());
        payload.put("timerStatus", currentTask.getTimerStatus().name());
        payload.put("timerSessionStartedAt", currentTask.getTimerSessionStartedAt() == null ? "" : currentTask.getTimerSessionStartedAt().toString());
        payload.put("timerStartedAtMillis", currentTask.getTimerStartedAtMillis());
        payload.put("timerAccumulatedSeconds", currentTask.getTimerAccumulatedSeconds());
        payload.put("totalTimeSpentSeconds", currentTask.getTotalTimeSpentSeconds());
        payload.put("formattedCompactTime", currentTask.getFormattedCompactTime());
        payload.put("rollbackStatuses", tasks.boardRollbackTargets(currentTask).stream()
                .map(TaskStatus::name)
                .collect(java.util.stream.Collectors.joining(",")));
        if (savedUpdate != null) {
            payload.put("progressId", savedUpdate.getId());
            payload.put("description", savedUpdate.getDescription());
            payload.put("updateCount", progress.forTask(id).size());
        }
        return payload;
    }

    private Object timelineEditConflict(String message, Long taskId, boolean isAjax, HttpServletRequest request, RedirectAttributes redirect) {
        if (isAjax) return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false, "error", message));
        redirect.addFlashAttribute("error", message);
        return timelineRedirect(request, taskId, "/tasks/" + taskId);
    }

    private Object mutationFailure(Long id, boolean ajax, RedirectAttributes redirect, String message) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        if (ajax) return ResponseEntity.badRequest().body(Map.of("success", false, "error", message));
        if (redirect != null) redirect.addFlashAttribute("error", message);
        return "redirect:/tasks/" + id;
    }

    private static boolean isAjaxRequest(HttpServletRequest request) {
        return request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
                || (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));
    }

    private String timelineRedirect(HttpServletRequest request, Long taskId, String fallback) {
        return "redirect:" + SecurityUtils.sanitizeTaskTimelineRedirect(request.getParameter("redirectUrl"), taskId, fallback);
    }

    private String progressReturnTarget(String redirectUrl, String fallback) {
        String historyTarget = SecurityUtils.sanitizeTaskTimelineRedirect(redirectUrl, null, null);
        return historyTarget != null ? historyTarget : SecurityUtils.sanitizeRedirectUrl(redirectUrl, fallback);
    }

    private record LinkInput(String url, String label) {}
}
