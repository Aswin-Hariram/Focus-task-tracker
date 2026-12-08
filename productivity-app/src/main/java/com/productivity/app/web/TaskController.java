package com.productivity.app.web;

import com.productivity.app.service.BackupService;
import com.productivity.app.service.TaskSearch;
import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.category.entity.Category;
import com.productivity.category.entity.CategoryIcon;
import com.productivity.category.service.CategoryService;
import com.productivity.core.security.SecurityUtils;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.service.ProgressService;
import com.productivity.progress.service.TaskTimelineService;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.core.io.Resource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/tasks")
public class TaskController {
    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final List<Integer> PAGE_SIZES = List.of(10, DEFAULT_PAGE_SIZE, 50, 100, 500);

    private final TaskService tasks;
    private final TaskSearch taskSearch;
    private final CategoryService categories;
    private final ProgressService progress;
    private final AttachmentService attachments;
    private final TaskActivityRepository activity;
    private final BackupService workspaceData;
    private final TaskTimelineService taskTimelines;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    public TaskController(TaskService tasks, TaskSearch taskSearch, CategoryService categories, ProgressService progress,
                          AttachmentService attachments, TaskActivityRepository activity,
                          BackupService workspaceData, TaskTimelineService taskTimelines) {
        this.tasks = tasks;
        this.taskSearch = taskSearch;
        this.categories = categories;
        this.progress = progress;
        this.attachments = attachments;
        this.activity = activity;
        this.workspaceData = workspaceData;
        this.taskTimelines = taskTimelines;
    }

    @GetMapping
    public String list(@RequestParam(required = false) String query,
                       @RequestParam(required = false) String field,
                       @RequestParam(required = false) Long category,
                       @RequestParam(required = false) TaskStatus status,
                       @RequestParam(required = false) Priority priority,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(defaultValue = "recent") String sort,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        boolean invalidRange = from != null && to != null && to.isBefore(from);
        Map<String, Long> counts = invalidRange
                ? emptyStatusCounts()
                : taskSearch.countByStatus(query, field, category, priority, from, to);
        long totalTasks = counts.values().stream().mapToLong(Long::longValue).sum();
        int filteredSize = status == null
                ? Math.toIntExact(totalTasks)
                : Math.toIntExact(counts.getOrDefault(status.name(), 0L));

        int pageSize = size != null && PAGE_SIZES.contains(size) ? size : DEFAULT_PAGE_SIZE;
        int pageCount = Math.max(1, (filteredSize + pageSize - 1) / pageSize);
        int currentPage = Math.max(1, Math.min(page, pageCount));
        int start = (currentPage - 1) * pageSize;
        int end = Math.min(start + pageSize, filteredSize);
        List<Task> pageTasks = invalidRange || filteredSize == 0
                ? List.of()
                : taskSearch.findPage(query, field, category, status, priority, from, to, sort, start, pageSize);

        model.addAttribute("pageTitle", "Tasks");
        model.addAttribute("tasks", pageTasks);
        model.addAttribute("taskCounts", counts);
        model.addAttribute("totalTasks", totalTasks);
        model.addAttribute("resultCount", filteredSize);
        model.addAttribute("currentPage", currentPage);
        model.addAttribute("pageCount", pageCount);
        model.addAttribute("pageSizes", PAGE_SIZES);
        model.addAttribute("pageSize", pageSize);
        model.addAttribute("pageStart", Math.max(1, currentPage - 2));
        model.addAttribute("pageEnd", Math.min(pageCount, currentPage + 2));
        model.addAttribute("firstResult", start + 1);
        model.addAttribute("lastResult", end);
        model.addAttribute("sort", sort);
        model.addAttribute("query", query);
        model.addAttribute("searchField", field);
        model.addAttribute("selectedCategory", category);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("selectedPriority", priority);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("invalidRange", invalidRange);
        model.addAttribute("categories", categories.findActive());
        model.addAttribute("statuses", TaskStatus.values());
        model.addAttribute("priorities", Priority.values());
        return "tasks/list";
    }

    private static Map<String, Long> emptyStatusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (var value : TaskStatus.values()) {
            counts.put(value.name(), 0L);
        }
        return counts;
    }

    public record SearchHit(String name, String category, String url, TaskSearch.Evidence evidence,
                            String status, String statusLabel, boolean starred) {}

    public record SearchPreview(List<SearchHit> matches, Map<String, Long> counts) {}

    @GetMapping("/search-preview")
    @ResponseBody
    public SearchPreview searchPreview(@RequestParam(defaultValue = "") String query,
                                       @RequestParam(defaultValue = "all") String field,
                                       HttpServletRequest request) {
        var preview = taskSearch.groupedPreview(query, field);
        return new SearchPreview(preview.matches().stream().map(match -> searchHit(match, request)).toList(),
                preview.counts());
    }

    @GetMapping("/suggestions")
    @ResponseBody
    public List<SearchHit> searchSuggestions(@RequestParam(defaultValue = "") String query,
                                             @RequestParam(required = false) String field,
                                             HttpServletRequest request) {
        return taskSearch.preview(query, field).stream()
                .map(match -> searchHit(match, request))
                .toList();
    }

    private static SearchHit searchHit(TaskSearch.Match match, HttpServletRequest request) {
        Task task = match.task();
        return new SearchHit(task.getName(), task.getCategory().getName(),
                request.getContextPath() + "/tasks/" + task.getId(), match.evidence(),
                task.getStatus().name(), task.getStatus().getLabel(), task.isStarred());
    }

    @GetMapping("/new")
    public String create(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate plannedDate,
                         @RequestParam(required = false) Long category,
                         Model model) {
        TaskForm form = new TaskForm();
        form.setPlannedDate(plannedDate == null ? LocalDate.now() : plannedDate);
        form.setCategoryId(category);
        model.addAttribute("taskForm", form);
        prepareForm(model, "Create task");
        return "tasks/form";
    }

    @GetMapping("/{id}/edit")
    public String edit(@PathVariable Long id, Model model) {
        model.addAttribute("taskForm", TaskForm.from(tasks.get(id))); prepareForm(model, "Edit task"); return "tasks/form";
    }

    @PostMapping("/save")
    public String save(@Valid @ModelAttribute TaskForm taskForm, BindingResult result,
                       HttpServletRequest request, Model model, RedirectAttributes redirect,
                       @RequestParam(required = false) List<Long> removeFileIds,
                       @RequestParam(required = false) List<Long> removeLinkIds) {
        List<TaskLinkInput> linkInputs = new ArrayList<>();
        String[] urls = request.getParameterValues("linkUrls");
        String[] labels = request.getParameterValues("linkLabels");
        if (urls != null) {
            for (int i = 0; i < urls.length; i++) {
                linkInputs.add(new TaskLinkInput(urls[i], labels != null && i < labels.length ? labels[i] : ""));
            }
        }
        if (taskForm.getLinkUrl() != null && !taskForm.getLinkUrl().isBlank()) {
            linkInputs.add(new TaskLinkInput(taskForm.getLinkUrl(), taskForm.getLinkLabel()));
        }
        model.addAttribute("taskLinkInputs", linkInputs.isEmpty() ? List.of(new TaskLinkInput("", "")) : linkInputs);
        var linksToSave = linkInputs.stream().filter(link -> !link.url().isBlank()).toList();
        try {
            linksToSave.forEach(link -> attachments.validateLink(link.label(), link.url()));
        } catch (IllegalArgumentException ex) {
            result.reject("task.link.invalid", ex.getMessage());
        }
        List<Long> filesToRemove = removeFileIds == null ? List.of() : removeFileIds.stream().distinct().toList();
        List<Long> linksToRemove = removeLinkIds == null ? List.of() : removeLinkIds.stream().distinct().toList();
        model.addAttribute("removeFileIds", filesToRemove);
        model.addAttribute("removeLinkIds", linksToRemove);
        Long taskId = taskForm.getId();
        if (!filesToRemove.isEmpty() && (taskId == null ||
                !attachments.filesForTask(taskId).stream().map(Attachment::getId).toList().containsAll(filesToRemove))) {
            result.reject("task.files.invalid", "One or more files could not be removed from this task.");
        }
        if (!linksToRemove.isEmpty() && (taskId == null ||
                !attachments.linksForTask(taskId).stream().map(link -> link.getId()).toList().containsAll(linksToRemove))) {
            result.reject("task.links.invalid", "One or more links could not be removed from this task.");
        }
        Map<Long, TaskLinkInput> editedLinks = new LinkedHashMap<>();
        if (taskId != null) {
            for (ReferenceLink savedLink : attachments.linksForTask(taskId)) {
                if (linksToRemove.contains(savedLink.getId())) {
                    continue;
                }
                String urlParam = request.getParameter("existingLinkUrl." + savedLink.getId());
                String labelParam = request.getParameter("existingLinkLabel." + savedLink.getId());
                if (urlParam != null || labelParam != null) {
                    TaskLinkInput edited = new TaskLinkInput(
                            urlParam != null ? urlParam : savedLink.getUrl(),
                            labelParam != null ? labelParam : (savedLink.getLabel() == null ? "" : savedLink.getLabel()));
                    editedLinks.put(savedLink.getId(), edited);
                    try {
                        attachments.validateLink(edited.label(), edited.url());
                    } catch (IllegalArgumentException ex) {
                        result.reject("task.link.invalid", ex.getMessage());
                    }
                }
            }
        }
        model.addAttribute("editedTaskLinks", editedLinks);
        List<MultipartFile> taskAttachments = new ArrayList<>();
        if (taskForm.getAttachments() != null) {
            taskAttachments.addAll(taskForm.getAttachments());
        }
        if (taskForm.getAttachment() != null && !taskForm.getAttachment().isEmpty()) {
            taskAttachments.add(taskForm.getAttachment());
        }
        try {
            attachments.validateUploadSizes(taskAttachments);
        } catch (IllegalArgumentException ex) {
            result.reject("task.files.limit", ex.getMessage());
        }
        if (result.hasErrors()) { prepareForm(model, taskForm.getId() == null ? "Create task" : "Edit task"); return "tasks/form"; }
        Task task = new Task();
        task.setId(taskForm.getId());
        task.setName(taskForm.getName()); task.setDescription(taskForm.getDescription()); task.setPlannedDate(taskForm.getPlannedDate());
        task.setDeadline(taskForm.getDeadline()); task.setPriority(taskForm.getPriority());
        task.setCategory(categories.get(taskForm.getCategoryId()));
        try {
            TaskStatus status = taskForm.getId() == null ? TaskStatus.YET_TO_START : taskForm.getStatus();
            String completionNote = taskForm.getId() == null ? null : taskForm.getCompletionNote();
            Task savedTask = persistSavedTask(task, status, completionNote, taskAttachments, editedLinks,
                    linksToSave, filesToRemove, linksToRemove);
            task = savedTask;
        } catch (IllegalArgumentException | IOException ex) {
            result.reject("task.invalid", ex.getMessage());
            prepareForm(model, taskForm.getId() == null ? "Create task" : "Edit task");
            return "tasks/form";
        }
        redirect.addFlashAttribute("success", taskForm.getId() == null ? "Task created" : "Task updated");
        return "redirect:/tasks/" + task.getId();
    }

    private Task persistSavedTask(Task task, TaskStatus status, String completionNote,
                                 List<MultipartFile> taskAttachments, Map<Long, TaskLinkInput> editedLinks,
                                 List<TaskLinkInput> linksToSave, List<Long> filesToRemove,
                                 List<Long> linksToRemove) throws IOException {
        if (transactionTemplate == null) {
            return executeSaveWrites(task, status, completionNote, taskAttachments, editedLinks,
                    linksToSave, filesToRemove, linksToRemove);
        }
        try {
            return transactionTemplate.execute(txStatus -> {
                try {
                    return executeSaveWrites(task, status, completionNote, taskAttachments, editedLinks,
                            linksToSave, filesToRemove, linksToRemove);
                } catch (IOException ex) {
                    txStatus.setRollbackOnly();
                    throw new java.io.UncheckedIOException(ex);
                }
            });
        } catch (java.io.UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    private Task executeSaveWrites(Task task, TaskStatus status, String completionNote,
                                   List<MultipartFile> taskAttachments, Map<Long, TaskLinkInput> editedLinks,
                                   List<TaskLinkInput> linksToSave, List<Long> filesToRemove,
                                   List<Long> linksToRemove) throws IOException {
        task = tasks.save(task, status, completionNote);
        for (MultipartFile f : taskAttachments) {
            if (f != null && !f.isEmpty()) {
                attachments.store(task.getId(), f);
            }
        }
        for (Map.Entry<Long, TaskLinkInput> entry : editedLinks.entrySet()) {
            attachments.editLink(task.getId(), entry.getKey(), entry.getValue().label(), entry.getValue().url());
        }
        for (TaskLinkInput link : linksToSave) {
            attachments.addLink(task.getId(), link.label(), link.url());
        }
        for (Long fileId : filesToRemove) {
            attachments.deleteFile(task.getId(), fileId);
        }
        for (Long linkId : linksToRemove) {
            attachments.deleteLink(task.getId(), linkId);
        }
        return task;
    }

    private Object mutationFailure(Long id, boolean ajax, RedirectAttributes redirect, String message) {
        org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        if (ajax) return ResponseEntity.badRequest().body(Map.of("success", false, "error", message));
        if (redirect != null) redirect.addFlashAttribute("error", message);
        return "redirect:/tasks/" + id;
    }

    public record TaskLinkInput(String url, String label) {}

    @PostMapping("/{id}/notes")
    public ResponseEntity<Void> saveNotes(@PathVariable Long id, @RequestParam String description) {
        try {
            tasks.updateDescription(id, description);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, Model model) {
        model.addAttribute("pageTitle", "Task details");
        Task task = tasks.get(id);
        model.addAttribute("task", task);
        model.addAttribute("maxDescriptionLength", Task.MAX_DESCRIPTION_LENGTH);

        var timeline = taskTimelines.forTask(task);
        model.addAttribute("taskTimeline", timeline);
        model.addAttribute("progressForm", new ProgressUpdate());
        model.addAttribute("files", attachments.filesForTask(id));
        model.addAttribute("links", attachments.linksForTask(id));
        model.addAttribute("statuses", TaskStatus.values());
        model.addAttribute("timeLogs", timeline.timeLogs());
        long currentSession = task.getActiveSessionSeconds(LocalDateTime.now());
        model.addAttribute("timerCurrentDisplay", Task.formatTimerDigits(currentSession));
        model.addAttribute("timerTotalDisplay", Task.formatTimerDigits(task.getTotalTimeSpentSeconds() + currentSession));
        return "tasks/detail";
    }

    @PostMapping("/{id}/duplicate")
    public String duplicate(@PathVariable Long id, RedirectAttributes redirect) {
        Task copy = tasks.duplicate(id);
        redirect.addFlashAttribute("success", "Task duplicated");
        return "redirect:/tasks/" + copy.getId();
    }

    @PostMapping("/{id}/rework")
    public String rework(@PathVariable Long id,
                         @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate plannedDate,
                         @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate deadline,
                         RedirectAttributes redirect) {
        try {
            Task reworked = tasks.startRework(id, plannedDate != null ? plannedDate : java.time.LocalDate.now(), deadline);
            redirect.addFlashAttribute("success", "Task rework started (Iteration " + reworked.getIteration() + "). Description and files are preserved.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/tasks/" + id;
    }

    @PostMapping("/complete-selected")
    @ResponseBody
    public Map<String, Boolean> completeSelected(@RequestParam List<Long> ids, HttpServletRequest request) {
        tasks.completeSelected(ids);
        request.setAttribute("completedTaskIds", ids);
        return Map.of("success", true);
    }

    @PostMapping("/{id}/status")
    @org.springframework.transaction.annotation.Transactional
    public Object status(@PathVariable Long id, @RequestParam TaskStatus status,
                         @RequestParam(required = false) String completionNote,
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

        List<MultipartFile> allFiles = new java.util.ArrayList<>();
        if (status == TaskStatus.COMPLETED) {
            if (request instanceof org.springframework.web.multipart.MultipartHttpServletRequest multipartRequest) {
                multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
            } else {
                if (files != null) allFiles.addAll(files);
                if (file != null) allFiles.addAll(file);
            }
            try {
                attachments.validateUploadSizes(allFiles);
            } catch (IllegalArgumentException ex) {
                if (isAjax) {
                    return ResponseEntity.badRequest().body(Map.of("success", false, "error", ex.getMessage()));
                }
                if (redirect != null) {
                    redirect.addFlashAttribute("error", ex.getMessage());
                }
                if (redirectUrl != null && !redirectUrl.isBlank()) {
                    return "redirect:" + SecurityUtils.sanitizeRedirectUrl(redirectUrl, "/tasks/" + id);
                }
                return "redirect:/tasks/" + id;
            }
        }

        tasks.changeStatus(id, status, completionNote);

        if (status == TaskStatus.COMPLETED) {
            for (MultipartFile f : allFiles) {
                if (f != null && !f.isEmpty()) {
                    try {
                        attachments.storeCompletionAttachment(id, f);
                    } catch (IOException | IllegalArgumentException ex) {
                        return mutationFailure(id, isAjax, redirect, "Error uploading file: " + ex.getMessage());
                    }
                }
            }

            List<String> urls = new java.util.ArrayList<>();
            List<String> labels = new java.util.ArrayList<>();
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
                            : u.trim();
                    try {
                        attachments.addLink(id, lbl, u.trim());
                    } catch (IllegalArgumentException ex) {
                        return mutationFailure(id, isAjax, redirect, "Error adding link: " + ex.getMessage());
                    }
                }
            }
        }

        if (isAjax) {
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "id", id,
                    "status", status.name(),
                    "statusLabel", status.getLabel()
            ));
        }

        if (redirect != null) {
            redirect.addFlashAttribute("success", status == TaskStatus.COMPLETED
                    ? "Task marked as completed with completion details"
                    : "Task status updated");
        }
        if (redirectUrl != null && !redirectUrl.isBlank()) {
            return "redirect:" + SecurityUtils.sanitizeRedirectUrl(redirectUrl, "/tasks/" + id);
        }
        return "redirect:/tasks/" + id;
    }

    @PostMapping("/{id}/archive")
    public String archive(@PathVariable Long id, RedirectAttributes redirect) {
        tasks.archive(id); redirect.addFlashAttribute("success", "Task archived"); return "redirect:/tasks";
    }

    @PostMapping("/{id}/star")
    public Object toggleStar(@PathVariable Long id,
                             @RequestParam(required = false) String redirectUrl,
                             RedirectAttributes redirect,
                             HttpServletRequest request) {
        Task updated = tasks.toggleStar(id);
        boolean isAjax = request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With")) ||
                (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));
        if (isAjax) {
            return ResponseEntity.ok(Map.of("id", updated.getId(), "starred", updated.isStarred()));
        }
        redirect.addFlashAttribute("success", updated.isStarred() ? "Added to Starred" : "Removed from Starred");
        return "redirect:" + SecurityUtils.sanitizeRedirectUrl(redirectUrl, "/tasks/" + id);
    }

    @PostMapping("/{id}/delete")
    public Object delete(@PathVariable Long id,
                         @RequestParam(required = false) String redirectUrl,
                         RedirectAttributes redirect,
                         HttpServletRequest request) {
        try {
            String taskName = workspaceData.deleteTask(id);

            boolean isAjax = request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With")) ||
                    (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));

            if (isAjax) {
                return ResponseEntity.ok(Map.of(
                        "success", true,
                        "taskId", id,
                        "deletedTaskId", id,
                        "taskName", taskName,
                        "deletedTaskName", taskName,
                        "undoUrl", "/tasks/" + id + "/undo-delete",
                        "message", "Task deleted"
                ));
            }

            if (redirect != null) {
                redirect.addFlashAttribute("success", "Task deleted");
                redirect.addFlashAttribute("deletedTaskId", id);
                redirect.addFlashAttribute("deletedTaskName", taskName);
            }
        } catch (IOException ex) {
            if (redirect != null) {
                redirect.addFlashAttribute("error", "Error removing task files: " + ex.getMessage());
            }
        }
        if (redirectUrl != null && !redirectUrl.isBlank()) {
            return "redirect:" + SecurityUtils.sanitizeRedirectUrl(redirectUrl, "/tasks");
        }
        return "redirect:/tasks";
    }

    @PostMapping("/{id}/undo-delete")
    public Object undoDelete(@PathVariable Long id,
                             HttpServletRequest request,
                             RedirectAttributes redirect) {
        String accept = request != null ? request.getHeader("Accept") : null;
        String requestedWith = request != null ? request.getHeader("X-Requested-With") : null;
        String fetchMode = request != null ? request.getHeader("Sec-Fetch-Mode") : null;
        boolean isHtmlFormSubmission = accept != null && accept.startsWith("text/html") && !"XMLHttpRequest".equalsIgnoreCase(requestedWith);
        boolean isAjax = !isHtmlFormSubmission && (
                "XMLHttpRequest".equalsIgnoreCase(requestedWith) ||
                (accept != null && (accept.contains("application/json") || accept.contains("*/*"))) ||
                "cors".equalsIgnoreCase(fetchMode) ||
                "same-origin".equalsIgnoreCase(fetchMode)
        );

        Task saved;
        try {
            saved = workspaceData.undoTaskDeletion(id);
        } catch (IOException ex) {
            String message = "Could not restore the task and its attachments.";
            if (isAjax) return ResponseEntity.internalServerError().body(Map.of("success", false, "message", message));
            redirect.addFlashAttribute("error", message);
            return "redirect:/tasks";
        }
        if (saved == null) {
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of(
                        "success", false,
                        "message", "Cannot undo deletion. Task is no longer in Trash."
                ));
            }
            if (redirect != null) {
                redirect.addFlashAttribute("error", "Cannot undo deletion. Task is no longer in Trash.");
            }
            return "redirect:/tasks";
        }

        if (isAjax) {
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "restored", true,
                    "id", saved.getId(),
                    "taskId", saved.getId(),
                    "name", saved.getName(),
                    "taskName", saved.getName(),
                    "message", "Task \"" + saved.getName() + "\" restored successfully"
            ));
        }

        if (redirect != null) {
            redirect.addFlashAttribute("info", "Task \"" + saved.getName() + "\" restored.");
        }
        return "redirect:/tasks/" + saved.getId();
    }

    @ExceptionHandler(TaskService.BoardMoveRejectedException.class)
    public ResponseEntity<Map<String, Object>> boardMoveRejected(TaskService.BoardMoveRejectedException exception) {
        return ResponseEntity.badRequest().body(Map.of("success", false, "error", exception.getMessage()));
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/{id}/progress")
    public Object addProgress(@PathVariable Long id,
                              @ModelAttribute("progressForm") ProgressUpdate update,
                              BindingResult result,
                              @RequestParam(required = false) TaskStatus status,
                              @RequestParam(required = false) TaskStatus expectedStatus,
                              @RequestParam(required = false) TaskService.CompletionTransition completionTransition,
                              @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate date,
                              @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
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

        Task locked = tasks.lockForTimelineEdit(id);
        if (expectedStatus != null && (date == null || status == null || locked.getStatus() != expectedStatus)) {
            throw new TaskService.BoardMoveRejectedException("The task status changed. Refresh the board and try again.");
        }
        if (completionTransition != null && (expectedStatus == null || status == null
                || (completionTransition == TaskService.CompletionTransition.REOPEN
                    ? expectedStatus != TaskStatus.COMPLETED || status == TaskStatus.COMPLETED
                    : expectedStatus.getBoardColumn() != TaskStatus.COMPLETED
                            || status.getBoardColumn() == TaskStatus.COMPLETED))) {
            throw new TaskService.BoardMoveRejectedException("Choose a destination and a completion action.");
        }
        if (expectedStatus == TaskStatus.COMPLETED && status != expectedStatus && completionTransition == null) {
            throw new TaskService.BoardMoveRejectedException("Choose how to change the completed task.");
        }

        String description = update.getDescription();
        boolean hasDescription = description != null && !description.isBlank();
        if (!hasDescription) {
            if (status == TaskStatus.IN_PROGRESS) {
                update.setDescription("Moved to In Progress");
            } else if (status == TaskStatus.YET_TO_START) {
                update.setDescription("Yet to apply");
            } else if (status == TaskStatus.COMPLETED) {
                update.setDescription("Completed");
            } else if (status == TaskStatus.BLOCKED) {
                update.setDescription("Blocked/Closed");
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

        List<MultipartFile> allFiles = new java.util.ArrayList<>();
        if (request instanceof org.springframework.web.multipart.MultipartHttpServletRequest multipartRequest) {
            multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
        } else {
            if (files != null) allFiles.addAll(files);
            if (file != null) allFiles.addAll(file);
        }
        try {
            attachments.validateUploadSizes(allFiles);
        } catch (IllegalArgumentException ex) {
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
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

        TaskActivity statusActivity = null;
        if (status != null) {
            String note = status == TaskStatus.COMPLETED && hasDescription ? description : null;
            if (date != null) {
                statusActivity = tasks.placeOnBoard(id, date, status, before, after, completionTransition, note, recordedAt);
            } else {
                statusActivity = tasks.updateStatus(id, status, note, recordedAt);
            }
        }

        boolean hasReminder = update.getReminder() != null && !update.getReminder().isBlank();
        boolean hasLinks = (linkUrl != null && !linkUrl.isBlank())
                || (linkUrls != null && linkUrls.stream().anyMatch(url -> url != null && !url.isBlank()));
        if (expectedStatus != null && !hasDescription && !hasReminder && !hasLinks
                && allFiles.stream().noneMatch(filePart -> filePart != null && !filePart.isEmpty())) {
            return ResponseEntity.ok(boardProgressPayload(id, tasks.get(id), null));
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

        List<String> urls = new java.util.ArrayList<>();
        List<String> labels = new java.util.ArrayList<>();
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
                        : u.trim();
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

    private Map<String, Object> boardProgressPayload(Long id, Task currentTask, ProgressUpdate savedUpdate) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", true);
        payload.put("taskId", id);
        payload.put("status", currentTask.getStatus().name());
        payload.put("statusLabel", currentTask.getStatus().getLabel());
        payload.put("timerStatus", currentTask.getTimerStatus().name());
        payload.put("timerStartedAtMillis", currentTask.getTimerStartedAtMillis());
        payload.put("timerAccumulatedSeconds", currentTask.getTimerAccumulatedSeconds());
        payload.put("totalTimeSpentSeconds", currentTask.getTotalTimeSpentSeconds());
        payload.put("formattedCompactTime", currentTask.getFormattedCompactTime());
        payload.put("rollbackStatuses", tasks.rollbackTargets(id).stream()
                .map(TaskStatus::name)
                .collect(java.util.stream.Collectors.joining(",")));
        if (savedUpdate != null) {
            payload.put("progressId", savedUpdate.getId());
            payload.put("description", savedUpdate.getDescription());
            payload.put("updateCount", progress.forTask(id).size());
        }
        return payload;
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/{taskId}/progress/activity/{activityId}/edit")
    public Object editActivityProgress(@PathVariable Long taskId, @PathVariable Long activityId,
                                       @RequestParam String description, @RequestParam(required = false) String reminder,
                                       @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                                       HttpServletRequest request, RedirectAttributes redirect) {
        var event = activity.findById(activityId)
                .filter(item -> taskId.equals(item.getTaskId())
                        && item.getAction() != Action.DELETED && item.getAction() != Action.RESTORED);
        if (event.isEmpty()) {
            boolean isAjax = request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
                    || (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Task activity could not be found."));
            }
            redirect.addFlashAttribute("error", "Task activity could not be found.");
            return timelineRedirect(request, "/tasks/" + taskId);
        }
        return saveProgressEdit(taskId, event.get().getProgressUpdateId(), event.get(), description, reminder, recordedAt, request, redirect);
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/{taskId}/progress/event/{action}/edit")
    public Object editUnrecordedProgress(@PathVariable Long taskId, @PathVariable Action action,
                                         @RequestParam String description, @RequestParam(required = false) String reminder,
                                         @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                                         HttpServletRequest request, RedirectAttributes redirect) {
        Task task = tasks.get(taskId);
        LocalDateTime occurredAt = switch (action) {
            case CREATED -> task.getCreatedAt();
            case COMPLETED -> task.getCompletedAt();
            default -> null;
        };
        if (occurredAt == null) {
            boolean isAjax = request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
                    || (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Task activity could not be found."));
            }
            redirect.addFlashAttribute("error", "Task activity could not be found.");
            return timelineRedirect(request, "/tasks/" + taskId);
        }
        TaskActivity event = activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                .filter(item -> item.getAction() == action && occurredAt.equals(item.getOccurredAt()))
                .findFirst().orElseGet(() -> new TaskActivity(taskId, task.getName(), task.getCategory().getId(),
                        task.getCategory().getName(), task.getCategory().getColor(), action, task.getStatus(), null,
                        occurredAt, action == Action.COMPLETED ? task.getCompletionNote() : null));
        return saveProgressEdit(taskId, event.getProgressUpdateId(), event, description, reminder, recordedAt, request, redirect);
    }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/{taskId}/progress/{progressId}/edit")
    public Object editProgress(@PathVariable Long taskId, @PathVariable Long progressId,
                               @RequestParam String description, @RequestParam(required = false) String reminder,
                               @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
                               HttpServletRequest request, RedirectAttributes redirect) {
        return saveProgressEdit(taskId, progressId, null, description, reminder, recordedAt, request, redirect);
    }

    private Object saveProgressEdit(Long taskId, Long progressId, TaskActivity event, String description,
                                    String reminder, LocalDateTime recordedAt, HttpServletRequest request, RedirectAttributes redirect) {
        boolean isAjax = request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
                || (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));
        try {
            if (progressId != null) {
                progress.requireBelongsToTask(progressId, taskId);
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
            Map<Long, TaskLinkInput> editedLinks = new LinkedHashMap<>();
            for (ReferenceLink link : savedLinks) {
                String url = request.getParameter("existingLinkUrl." + link.getId());
                if (url != null && request.getParameter("removeLink." + link.getId()) == null) {
                    String label = request.getParameter("existingLinkLabel." + link.getId());
                    attachments.validateLink(label, url);
                    editedLinks.put(link.getId(), new TaskLinkInput(url, label));
                }
            }
            List<TaskLinkInput> newLinks = new ArrayList<>();
            String[] urls = request.getParameterValues("linkUrls");
            String[] labels = request.getParameterValues("linkLabels");
            if (urls != null) {
                for (int i = 0; i < urls.length; i++) {
                    if (urls[i].isBlank()) continue;
                    String label = labels != null && i < labels.length ? labels[i] : null;
                    attachments.validateLink(label, urls[i]);
                    newLinks.add(new TaskLinkInput(urls[i], label));
                }
            }

            var multipart = org.springframework.web.util.WebUtils.getNativeRequest(request,
                    org.springframework.web.multipart.MultipartHttpServletRequest.class);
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
            if (reopening != null) {
                event = reopenAt(reopening, recordedAt);
            } else if (event != null && recordedAt != null) {
                tasks.correctMilestoneDate(event, recordedAt);
                activity.save(event);
            }
            String successMessage = reopening == null ? "Progress update saved" : "Task reopened as iteration " + reopening.getIteration();
            if (dateOnly) {
                String message = reopening == null ? "Timeline date saved" : successMessage;
                if (isAjax) return ResponseEntity.ok(Map.of("success", true, "message", message));
                redirect.addFlashAttribute("success", message);
                return timelineRedirect(request, "/tasks/" + taskId);
            }

            if (progressId == null) {
                progressId = progress.addForActivity(taskId, progressTime, description, reminder).getId();
                if (event != null) {
                    event.setProgressUpdateId(progressId);
                    activity.save(event);
                }
            } else {
                progress.edit(taskId, progressId, description, reminder, progressTime);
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
                TaskLinkInput link = entry.getValue();
                attachments.editProgressLink(taskId, progressId, entry.getKey(), link.label(), link.url());
            }
            for (TaskLinkInput link : newLinks) {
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
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", ex.getMessage()));
            }
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, "/tasks/" + taskId);
    }

    private Object timelineEditConflict(String message, Long taskId, boolean isAjax, HttpServletRequest request, RedirectAttributes redirect) {
        if (isAjax) return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false, "error", message));
        redirect.addFlashAttribute("error", message);
        return timelineRedirect(request, "/tasks/" + taskId);
    }

    private TaskActivity reopenAt(Task task, LocalDateTime startedAt) {
        Long taskId = task.getId();
        LocalDateTime completedAt = task.getCompletedAt();
        boolean hasCompletion = activity.findByTaskIdOrderByOccurredAtDescIdDesc(taskId).stream()
                .anyMatch(event -> event.getAction() == Action.COMPLETED && completedAt.equals(event.getOccurredAt()));
        if (!hasCompletion) {
            activity.save(new TaskActivity(taskId, task.getName(), task.getCategory().getId(), task.getCategory().getName(),
                    task.getCategory().getColor(), Action.COMPLETED, TaskStatus.COMPLETED, null,
                    completedAt, task.getCompletionNote()));
        }
        long previousEventId = activity.findFirstByTaskIdOrderByIdDesc(taskId).map(TaskActivity::getId).orElse(0L);
        tasks.reopenFromTimeline(task, startedAt);
        // PostgreSQL records the status change when the task update is flushed.
        TaskActivity reopened = activity.findFirstByTaskIdOrderByIdDesc(taskId)
                .filter(event -> event.getId() > previousEventId && event.getAction() == Action.STATUS_CHANGED
                        && event.getPreviousStatus() == TaskStatus.COMPLETED && event.getStatus() == TaskStatus.IN_PROGRESS)
                .orElseGet(() -> new TaskActivity(taskId, task.getName(), task.getCategory().getId(), task.getCategory().getName(),
                        task.getCategory().getColor(), Action.STATUS_CHANGED, TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED,
                        startedAt, null));
        reopened.setOccurredAt(startedAt);
        return activity.save(reopened);
    }

    public enum ResourceDisposition { MOVE, DELETE }

    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/{taskId}/progress/{progressId}/delete")

    public Object deleteProgress(@PathVariable Long taskId, @PathVariable Long progressId,
                                 @RequestParam(defaultValue = "DELETE") ResourceDisposition resourceDisposition,
                                 HttpServletRequest request, RedirectAttributes redirect) {
        boolean isAjax = request != null && ("XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
                || (request.getHeader("Accept") != null && request.getHeader("Accept").contains("application/json")));
        progress.requireBelongsToTask(progressId, taskId);
        if (resourceDisposition == ResourceDisposition.MOVE) {
            attachments.moveProgressResourcesToTask(progressId);
        } else {
            attachments.deleteAllForProgress(progressId);
        }
        // The foreign key clears the note reference and keeps the milestone.
        progress.delete(taskId, progressId);
        if (isAjax) {
            return ResponseEntity.ok(Map.of("success", true, "message", "Progress update deleted", "progressId", progressId));
        }
        redirect.addFlashAttribute("success", "Progress update deleted");
        return timelineRedirect(request, "/tasks/" + taskId);
    }

    @PostMapping("/{id}/attachments")
    public Object upload(@PathVariable Long id,
                         @RequestParam(required = false) List<MultipartFile> files,
                         @RequestParam(required = false) List<MultipartFile> file,
                         HttpServletRequest request,
                         RedirectAttributes redirect) {
        List<MultipartFile> allFiles = new java.util.ArrayList<>();
        if (request instanceof org.springframework.web.multipart.MultipartHttpServletRequest multipartRequest) {
            multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
        } else {
            if (files != null) allFiles.addAll(files);
            if (file != null) allFiles.addAll(file);
        }
        boolean ajax = "XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"));
        int count = 0;
        try {
            attachments.validateUploadSizes(allFiles);
            for (MultipartFile f : allFiles) {
                if (f != null && !f.isEmpty()) {
                    attachments.store(id, f);
                    count++;
                }
            }
            if (ajax) {
                if (count == 0) return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Choose a file to upload"));
                return ResponseEntity.ok(Map.of("success", true));
            }
            if (count > 0) {
                redirect.addFlashAttribute("success", count == 1 ? "Attachment uploaded" : count + " attachments uploaded");
            }
        } catch (IOException | IllegalArgumentException ex) {
            String error = ex.getMessage() == null ? "Could not save the files." : ex.getMessage();
            if (ajax) {
                if (count > 0) error = count + " file(s) saved before the upload stopped. Check the task before retrying. " + error;
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", error));
            }
            redirect.addFlashAttribute("error", error);
        }
        return "redirect:/tasks/" + id;
    }

    @PostMapping("/{taskId}/progress/{progressId}/attachments")
    public String uploadProgressAttachment(@PathVariable Long taskId, @PathVariable Long progressId,
                                           @RequestParam(required = false) List<MultipartFile> files,
                                           @RequestParam(required = false) List<MultipartFile> file,
                                           HttpServletRequest request,
                                           RedirectAttributes redirect) {
        try {
            progress.requireBelongsToTask(progressId, taskId);
            List<MultipartFile> allFiles = new java.util.ArrayList<>();
            if (request instanceof org.springframework.web.multipart.MultipartHttpServletRequest multipartRequest) {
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

    @GetMapping("/{taskId}/attachments/{attachmentId}")
    public ResponseEntity<Resource> download(@PathVariable Long taskId, @PathVariable Long attachmentId,
                                             @RequestParam(defaultValue = "false") boolean preview) throws IOException {
        Attachment attachment = attachments.get(attachmentId);
        if (!attachment.getTaskId().equals(taskId)) throw new IllegalArgumentException("Attachment does not belong to this task");
        String safeFilename = SecurityUtils.sanitizeFilename(attachment.getOriginalName());
        String previewType = preview ? attachment.getPreviewContentType() : null;
        ContentDisposition.Builder disposition = previewType != null ? ContentDisposition.inline() : ContentDisposition.attachment();
        String responseType = previewType == null ? attachment.getContentType() : previewType;
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(responseType))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(safeFilename).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate")
                .body(attachments.load(attachment));
    }

    @PostMapping("/{taskId}/attachments/{attachmentId}/rename")
    public String renameAttachment(@PathVariable Long taskId, @PathVariable Long attachmentId,
                                   @RequestParam String name, HttpServletRequest request, RedirectAttributes redirect) {
        try {
            attachments.renameFile(taskId, attachmentId, name);
            redirect.addFlashAttribute("success", "File renamed");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, "/tasks/" + taskId);
    }

    @PostMapping("/{taskId}/attachments/{attachmentId}/delete")
    public String deleteAttachment(@PathVariable Long taskId, @PathVariable Long attachmentId, HttpServletRequest request, RedirectAttributes redirect) {
        try { attachments.deleteFile(taskId, attachmentId); redirect.addFlashAttribute("success", "Attachment deleted"); }
        catch (IOException | IllegalArgumentException ex) { redirect.addFlashAttribute("error", ex.getMessage()); }
        return timelineRedirect(request, "/tasks/" + taskId);
    }

    @PostMapping("/{id}/links")
    public String addLink(@PathVariable Long id, @RequestParam String label, @RequestParam String url, RedirectAttributes redirect) {
        try { attachments.addLink(id, label, url); redirect.addFlashAttribute("success", "Reference link added"); }
        catch (IllegalArgumentException ex) { redirect.addFlashAttribute("error", ex.getMessage()); }
        return "redirect:/tasks/" + id + "#taskResourceLinksTitle";
    }

    @PostMapping("/{taskId}/links/{linkId}/edit")
    public String editLink(@PathVariable Long taskId, @PathVariable Long linkId,
                           @RequestParam String label, @RequestParam String url, RedirectAttributes redirect) {
        try {
            attachments.editLink(taskId, linkId, label, url);
            redirect.addFlashAttribute("success", "Reference link updated");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/tasks/" + taskId + "#taskResourceLinksTitle";
    }

    @PostMapping("/{taskId}/links/{linkId}/delete")
    public String deleteLink(@PathVariable Long taskId, @PathVariable Long linkId, RedirectAttributes redirect) {
        try { attachments.deleteLink(taskId, linkId); redirect.addFlashAttribute("success", "Reference link deleted"); }
        catch (IllegalArgumentException ex) { redirect.addFlashAttribute("error", ex.getMessage()); }
        return "redirect:/tasks/" + taskId + "#taskResourceLinksTitle";
    }

    @PostMapping("/{id}/timer/start")
    @ResponseBody
    public ResponseEntity<?> startTimer(@PathVariable Long id, @RequestParam(required = false) String note,
                                        HttpServletRequest request, RedirectAttributes redirect) {
        try {
            Task task = tasks.startTimer(id, note);
            if (isJsonRequest(request)) {
                return ResponseEntity.ok(timerStatusPayload(task));
            }
            redirect.addFlashAttribute("success", "Timer started for " + task.getName());
        } catch (IllegalArgumentException ex) {
            if (isJsonRequest(request)) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false, "error", ex.getMessage()));
            }
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return ResponseEntity.status(HttpStatus.SEE_OTHER).header(HttpHeaders.LOCATION, refererOrDetail(request, id)).build();
    }

    @PostMapping("/{id}/timer/pause")
    @ResponseBody
    public ResponseEntity<?> pauseTimer(@PathVariable Long id, HttpServletRequest request, RedirectAttributes redirect) {
        Task task = tasks.pauseTimer(id);
        if (isJsonRequest(request)) {
            return ResponseEntity.ok(timerStatusPayload(task));
        }
        redirect.addFlashAttribute("success", "Timer paused for " + task.getName());
        return ResponseEntity.status(HttpStatus.SEE_OTHER).header(HttpHeaders.LOCATION, refererOrDetail(request, id)).build();
    }

    @PostMapping("/{id}/timer/stop")
    @ResponseBody
    public ResponseEntity<?> stopTimer(@PathVariable Long id,
                                       @RequestParam(required = false) String note,
                                       HttpServletRequest request, RedirectAttributes redirect) {
        Task task = tasks.stopTimer(id, note);
        if (isJsonRequest(request)) {
            return ResponseEntity.ok(timerStatusPayload(task));
        }
        redirect.addFlashAttribute("success", "Timer stopped for " + task.getName() + ". Total time: " + task.getFormattedTotalTime());
        return ResponseEntity.status(HttpStatus.SEE_OTHER).header(HttpHeaders.LOCATION, refererOrDetail(request, id)).build();
    }

    @PostMapping("/{id}/timer/sessions/{sessionId}/note")
    public String updateSessionNote(@PathVariable Long id, @PathVariable Long sessionId,
                                    @RequestParam String note, RedirectAttributes redirect) {
        tasks.updateSessionNote(id, sessionId, note);
        redirect.addFlashAttribute("success", "Work session note updated.");
        return "redirect:/tasks/" + id + "#work-session-" + sessionId;
    }

    @PostMapping("/{id}/timer/sessions/{sessionId}/edit")
    public String updateSession(@PathVariable Long id, @PathVariable Long sessionId,
                                @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime startedAt,
                                @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME) LocalDateTime endedAt,
                                @RequestParam(required = false) String note,
                                HttpServletRequest request, RedirectAttributes redirect) {
        try {
            tasks.updateSession(id, sessionId, startedAt, endedAt, note);
            redirect.addFlashAttribute("success", "Work session updated.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, "/tasks/" + id + "#work-session-" + sessionId);
    }

    @PostMapping("/{taskId}/iterations/{iterationNumber}/edit")
    public String updateIterationCompletionNote(@PathVariable Long taskId, @PathVariable int iterationNumber,
                                                @RequestParam(required = false) String completionNote,
                                                HttpServletRequest request, RedirectAttributes redirect) {
        try {
            tasks.updateIterationCompletionNote(taskId, iterationNumber, completionNote);
            redirect.addFlashAttribute("success", "Iteration completion note updated.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, "/tasks/" + taskId + "#pastIterationsAccordion");
    }

    @GetMapping("/{id}/timer/status")
    @ResponseBody
    public ResponseEntity<?> timerStatus(@PathVariable Long id) {
        Task task = tasks.get(id);
        return ResponseEntity.ok(timerStatusPayload(task));
    }

    @GetMapping("/timer/active")
    @ResponseBody
    public ResponseEntity<?> activeTimer(@RequestParam(defaultValue = "false") boolean includeDayTotals) {
        var activeList = tasks.getActiveTimers();
        if (activeList.isEmpty()) {
            return ResponseEntity.ok(Map.of("hasActive", false, "count", 0, "activeTasks", List.of()));
        }
        LocalDate day = LocalDate.now();
        List<Map<String, Object>> taskPayloads = activeList.stream().map(task -> {
            var item = timerStatusPayload(task);
            if (includeDayTotals) item.put("todayBaseSeconds", tasks.timerDayBaseSeconds(task, day));
            return item;
        }).toList();
        Map<String, Object> payload = new LinkedHashMap<>(taskPayloads.get(0));
        if (includeDayTotals) {
            var zone = java.time.ZoneId.systemDefault();
            payload.put("timerDayStart", day.atStartOfDay(zone).toInstant().toEpochMilli());
            payload.put("timerNextDayStart", day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        }
        payload.put("hasActive", true);
        payload.put("count", activeList.size());
        payload.put("activeTasks", taskPayloads);
        return ResponseEntity.ok(payload);
    }

    private boolean isJsonRequest(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        String requestedWith = request.getHeader("X-Requested-With");
        return (accept != null && accept.contains(MediaType.APPLICATION_JSON_VALUE)) || "XMLHttpRequest".equalsIgnoreCase(requestedWith);
    }

    private String timelineRedirect(HttpServletRequest request, String fallback) {
        String target = historyTimelineTarget(request.getParameter("redirectUrl"));
        return "redirect:" + (target != null ? target : fallback);
    }

    private String progressReturnTarget(String redirectUrl, String fallback) {
        String historyTarget = historyTimelineTarget(redirectUrl);
        return historyTarget != null ? historyTarget : SecurityUtils.sanitizeRedirectUrl(redirectUrl, fallback);
    }

    private String historyTimelineTarget(String target) {
        if (target == null) return null;
        try {
            URI uri = URI.create(target);
            if (!uri.isAbsolute() && uri.getRawAuthority() == null && "/history".equals(uri.getRawPath())
                    && (uri.getRawFragment() == null || "history-task".equals(uri.getRawFragment()))) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException ignored) {
            // Invalid return URLs fall back to the task.
        }
        return null;
    }

    private String refererOrDetail(HttpServletRequest request, Long id) {
        String referer = request.getHeader("Referer");
        if (referer != null) {
            try {
                java.net.URI uri = java.net.URI.create(referer);
                String path = uri.getRawPath();
                if (path != null && !path.isEmpty()) {
                    return SecurityUtils.sanitizeRedirectUrl(path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()), "/tasks/" + id);
                }
            } catch (IllegalArgumentException ignored) {
                // Fall back to the task when the browser supplies a malformed URL.
            }
        }
        return "/tasks/" + id;
    }

    private Map<String, Object> timerStatusPayload(Task task) {
        LocalDateTime now = LocalDateTime.now();
        long activeSession = task.getActiveSessionSeconds(now);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("success", true);
        map.put("taskId", task.getId());
        map.put("taskName", task.getName());
        map.put("categoryName", task.getCategory() != null ? task.getCategory().getName() : "");
        map.put("priority", task.getPriority() != null ? task.getPriority().name() : "");
        map.put("priorityLabel", task.getPriority() != null ? task.getPriority().getLabel() : "");
        map.put("timerStatus", task.getTimerStatus().name());
        map.put("timerStartedAt", task.getTimerStartedAt() != null ? task.getTimerStartedAt().toString() : null);
        map.put("startedTimeLabel", task.getTimerStartedAt() != null
                ? task.getTimerStartedAt().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a")) : null);
        map.put("timerStartedAtMillis", task.getTimerStartedAtMillis());
        map.put("timerAccumulatedSeconds", task.getTimerAccumulatedSeconds());
        map.put("timerSessionNote", task.getTimerSessionNote());
        map.put("activeSessionSeconds", activeSession);
        map.put("totalTimeSpentSeconds", task.getTotalTimeSpentSeconds());
        map.put("effectiveTotalSeconds", task.getEffectiveTotalSeconds(now));
        map.put("formattedTotalTime", task.getFormattedTotalTime());
        map.put("formattedCompactTime", task.getFormattedCompactTime());
        map.put("formattedActiveSession", Task.formatSeconds(activeSession));
        return map;
    }

    private void prepareForm(Model model, String title) {
        model.addAttribute("pageTitle", title);
        List<Category> formCategories = new ArrayList<>(categories.findActive());
        TaskForm form = (TaskForm) model.getAttribute("taskForm");
        if (form != null && form.getCategoryId() != null
                && formCategories.stream().noneMatch(category -> category.getId().equals(form.getCategoryId()))) {
            try {
                formCategories.add(0, categories.get(form.getCategoryId()));
            } catch (RuntimeException ignored) {
                // Keep active categories only if the referenced category no longer exists.
            }
        }
        model.addAttribute("categories", formCategories);
        model.addAttribute("categoryIcons", CategoryIcon.values());
        model.addAttribute("statuses", TaskStatus.values());
        model.addAttribute("priorities", Priority.values());
        Long id = form != null ? form.getId() : null;
        model.addAttribute("savedFiles", id == null ? List.of() : attachments.filesForTask(id));
        model.addAttribute("savedLinks", id == null ? List.of() : attachments.linksForTask(id));
        if (!model.containsAttribute("removeFileIds")) model.addAttribute("removeFileIds", List.of());
        if (!model.containsAttribute("removeLinkIds")) model.addAttribute("removeLinkIds", List.of());
        if (!model.containsAttribute("editedTaskLinks")) model.addAttribute("editedTaskLinks", Map.of());
        if (!model.containsAttribute("taskLinkInputs")) {
            model.addAttribute("taskLinkInputs", List.of(new TaskLinkInput("", "")));
        }
    }
}
