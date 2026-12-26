package com.productivity.task.controller;

import com.productivity.category.entity.Category;
import com.productivity.category.entity.CategoryIcon;
import com.productivity.category.service.CategoryService;
import com.productivity.core.port.ExportArchivePort;
import com.productivity.framework.port.TaskAttachmentPort;
import com.productivity.framework.port.TaskTimelinePort;
import com.productivity.framework.port.TaskTrashPort;
import com.productivity.framework.security.SecurityUtils;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.service.TaskCsvExport;
import com.productivity.task.service.TaskExcelExport;
import com.productivity.task.service.TaskSearch;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.TaskTableRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/tasks")
public class TaskController {
    private static final Logger LOG = LoggerFactory.getLogger(TaskController.class);
    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final List<Integer> PAGE_SIZES = List.of(10, DEFAULT_PAGE_SIZE, 50, 100, 500);

    private final TaskService tasks;
    private final TaskSearch taskSearch;
    private final CategoryService categories;
    private final TaskAttachmentPort attachments;
    private final TaskTimelinePort taskTimelines;
    private final TaskTrashPort workspaceData;
    private final TaskCsvExport csvExport;
    private final TaskExcelExport excelExport;
    private final ExportArchivePort exportArchive;

    @Autowired(required = false)
    private TransactionTemplate transactionTemplate;

    public TaskController(
            TaskService tasks,
            TaskSearch taskSearch,
            CategoryService categories,
            TaskAttachmentPort attachments,
            TaskTimelinePort taskTimelines,
            TaskTrashPort workspaceData,
            @Autowired(required = false) TaskCsvExport csvExport,
            @Autowired(required = false) TaskExcelExport excelExport,
            @Autowired(required = false) ExportArchivePort exportArchive) {
        this.tasks = tasks;
        this.taskSearch = taskSearch;
        this.categories = categories;
        this.attachments = attachments;
        this.taskTimelines = taskTimelines;
        this.workspaceData = workspaceData;
        this.csvExport = csvExport;
        this.excelExport = excelExport;
        this.exportArchive = exportArchive;
    }

    @GetMapping
    public String list(@RequestParam(required = false) String query,
                       @RequestParam(required = false) String field,
                       @RequestParam(required = false) Long category,
                       @RequestParam(required = false) TaskStatus status,
                       @RequestParam(required = false) Priority priority,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(defaultValue = "planned-desc") String sort,
                       @RequestParam(required = false) Boolean archived,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestParam(required = false) Integer size,
                       Model model) {
        boolean showArchived = Boolean.TRUE.equals(archived);
        boolean invalidRange = from != null && to != null && to.isBefore(from);
        Map<String, Long> counts = invalidRange
                ? emptyStatusCounts()
                : taskSearch.countByStatus(query, field, category, priority, from, to, showArchived);
        long totalTasks = counts.values().stream().mapToLong(Long::longValue).sum();
        int filteredSize = status == null
                ? Math.toIntExact(totalTasks)
                : Math.toIntExact(counts.getOrDefault(status.name(), 0L));

        int pageSize = size != null && PAGE_SIZES.contains(size) ? size : DEFAULT_PAGE_SIZE;
        int pageCount = Math.max(1, (filteredSize + pageSize - 1) / pageSize);
        int currentPage = Math.max(1, Math.min(page, pageCount));
        int start = (currentPage - 1) * pageSize;
        int end = Math.min(start + pageSize, filteredSize);
        boolean sortTime = "time-asc".equals(sort) || "time-desc".equals(sort);
        List<TaskTableRow> pageRows = invalidRange || filteredSize == 0
                ? List.of()
                : tasks.withIterationLoggedSeconds(taskSearch.findTablePage(
                        query, field, category, status, priority, from, to, sort, showArchived, sortTime ? 0 : start, sortTime ? filteredSize : pageSize));
        if (sortTime) {
            var byTime = java.util.Comparator.comparingLong((TaskTableRow row) ->
                    row.loggedSeconds() == null ? row.task().getTotalTimeSpentSeconds() : row.loggedSeconds());
            pageRows = pageRows.stream().sorted("time-desc".equals(sort) ? byTime.reversed() : byTime)
                    .skip(start).limit(pageSize).toList();
        }

        model.addAttribute("pageTitle", showArchived ? "Archived tasks" : "Tasks");
        model.addAttribute("archived", showArchived);
        model.addAttribute("archivedCount", tasks.archivedCount());
        model.addAttribute("tasks", pageRows.stream().map(TaskTableRow::task).toList());
        model.addAttribute("taskRows", pageRows);
        model.addAttribute("rolloverPausedTaskIds", tasks.rolloverPausedTaskIds(pageRows.stream()
                .filter(row -> !row.historical()).map(row -> row.task().getId()).distinct().toList()));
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

    public record SearchPreview(List<SearchHit> matches, Map<String, Long> counts,
                                List<SearchHit> attachments, List<SearchHit> links, boolean hasMore) {}

    @GetMapping("/search-preview")
    @ResponseBody
    public SearchPreview searchPreview(@RequestParam(defaultValue = "") String query,
                                       @RequestParam(defaultValue = "all") String field,
                                       @RequestParam(defaultValue = "0") int page,
                                       HttpServletRequest request) {
        if (page < 0 || page > Integer.MAX_VALUE / TaskSearch.PREVIEW_PAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid search page");
        }
        var preview = taskSearch.groupedPreview(query, field, page);
        return new SearchPreview(preview.matches().stream().map(match -> searchHit(match, request)).toList(),
                preview.counts(),
                preview.attachments().stream().map(match -> searchHit(match, request)).toList(),
                preview.links().stream().map(match -> searchHit(match, request)).toList(), preview.hasMore());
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
                         @RequestParam(required = false) TaskStatus status,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) java.time.LocalTime asOf,
                         Model model) {
        TaskForm form = new TaskForm();
        form.setBoardAsOf(asOf);
        form.setPlannedDate(plannedDate == null ? LocalDate.now() : plannedDate);
        form.setCategoryId(category);
        if (status != null) {
            model.addAttribute("initialStatus", status);
        }
        model.addAttribute("taskForm", form);
        prepareForm(model, "Create task");
        return "tasks/form";
    }

    @GetMapping("/{id}/edit")
    public String edit(@PathVariable Long id, Model model) {
        Task existing = tasks.get(id);
        model.addAttribute("taskForm", TaskForm.from(existing));
        model.addAttribute("originalStatus", existing.getStatus());
        prepareForm(model, "Edit task", existing);
        return "tasks/form";
    }

    @PostMapping("/save")
    public String save(@Valid @ModelAttribute TaskForm taskForm, BindingResult result,
                       HttpServletRequest request, Model model, RedirectAttributes redirect,
                       @RequestParam(required = false) List<Long> removeFileIds,
                       @RequestParam(required = false) List<Long> removeLinkIds,
                       @RequestParam(required = false) TaskService.CompletionTransition completionTransition,
                       @RequestParam(required = false) TaskStatus initialStatus) {
        if (taskForm.getId() == null && initialStatus != null) {
            model.addAttribute("initialStatus", initialStatus);
        }
        List<TaskLinkInput> linkInputs = collectLinkInputs(request, taskForm.getLinkUrl(), taskForm.getLinkLabel());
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
        Task existing = taskId == null ? null : tasks.findById(taskId).orElse(null);
        List<Long> allowedFileIds = existing == null
                ? (taskId == null ? List.of() : attachments.taskLevelAttachmentIds(taskId))
                : attachments.taskLevelAttachmentIds(taskId, existing.getIteration(), tasks.attachmentIterationStartMap(taskId));
        List<TaskAttachmentPort.SavedLinkInfo> allowedLinks = existing == null
                ? (taskId == null ? List.of() : attachments.taskLevelLinks(taskId))
                : attachments.taskLevelLinks(taskId, existing.getIteration(), tasks.attachmentIterationStartMap(taskId));
        if (!filesToRemove.isEmpty() && (taskId == null || !allowedFileIds.containsAll(filesToRemove))) {
            result.reject("task.files.invalid", "One or more files could not be removed from this task.");
        }
        if (!linksToRemove.isEmpty() && (taskId == null ||
                !allowedLinks.stream().map(TaskAttachmentPort.SavedLinkInfo::id).toList().containsAll(linksToRemove))) {
            result.reject("task.links.invalid", "One or more links could not be removed from this task.");
        }
        Map<Long, TaskLinkInput> editedLinks = new LinkedHashMap<>();
        if (taskId != null) {
            for (TaskAttachmentPort.SavedLinkInfo savedLink : allowedLinks) {
                if (linksToRemove.contains(savedLink.id())) {
                    continue;
                }
                String urlParam = request.getParameter("existingLinkUrl." + savedLink.id());
                String labelParam = request.getParameter("existingLinkLabel." + savedLink.id());
                if (urlParam != null || labelParam != null) {
                    TaskLinkInput edited = new TaskLinkInput(
                            urlParam != null ? urlParam : savedLink.url(),
                            labelParam != null ? labelParam : (savedLink.label() == null ? "" : savedLink.label()));
                    editedLinks.put(savedLink.id(), edited);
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
            TaskStatus status = taskForm.getId() == null
                    ? (initialStatus != null ? initialStatus : TaskStatus.YET_TO_START)
                    : taskForm.getStatus();
            LocalDateTime boardEffectiveTime = taskForm.getId() == null && taskForm.getBoardAsOf() != null
                    && task.getPlannedDate() != null && task.getPlannedDate().isBefore(LocalDate.now())
                    ? task.getPlannedDate().atTime(taskForm.getBoardAsOf()) : null;
            if (taskForm.getId() == null && status == TaskStatus.COMPLETED) {
                LocalDateTime now = LocalDateTime.now();
                LocalDate planned = task.getPlannedDate();
                if (planned != null && planned.isAfter(now.toLocalDate())) {
                    throw new IllegalArgumentException("Choose today or an earlier date to create a completed task.");
                }
                if (planned != null && planned.isBefore(now.toLocalDate())) {
                    task.setCompletedAt(boardEffectiveTime != null ? boardEffectiveTime : planned.atTime(now.toLocalTime()));
                }
            }
            String completionNote = taskForm.getId() == null ? null : taskForm.getCompletionNote();
            Task savedTask = persistSavedTask(task, status, completionNote, completionTransition,
                    taskAttachments, editedLinks, linksToSave, filesToRemove, linksToRemove, taskForm.getExpectedVersion(), boardEffectiveTime);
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
                                 TaskService.CompletionTransition completionTransition,
                                 List<MultipartFile> taskAttachments, Map<Long, TaskLinkInput> editedLinks,
                                 List<TaskLinkInput> linksToSave, List<Long> filesToRemove,
                                 List<Long> linksToRemove, String expectedVersion, LocalDateTime boardEffectiveTime) throws IOException {
        if (transactionTemplate == null) {
            return executeSaveWrites(task, status, completionNote, completionTransition, taskAttachments,
                    editedLinks, linksToSave, filesToRemove, linksToRemove, expectedVersion, boardEffectiveTime);
        }
        try {
            return transactionTemplate.execute(txStatus -> {
                try {
                    return executeSaveWrites(task, status, completionNote, completionTransition, taskAttachments,
                            editedLinks, linksToSave, filesToRemove, linksToRemove, expectedVersion, boardEffectiveTime);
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
                                   TaskService.CompletionTransition completionTransition,
                                   List<MultipartFile> taskAttachments, Map<Long, TaskLinkInput> editedLinks,
                                   List<TaskLinkInput> linksToSave, List<Long> filesToRemove,
                                   List<Long> linksToRemove, String expectedVersion, LocalDateTime boardEffectiveTime) throws IOException {
        if (task.getId() != null && expectedVersion != null && !expectedVersion.isBlank()) {
            Task current = tasks.lockForTimelineEdit(task.getId());
            if (current.getUpdatedAt() == null || !current.getUpdatedAt().toString().equals(expectedVersion)) {
                throw new IllegalArgumentException("This task changed after you opened the form. Reload it before saving.");
            }
        }
        task = tasks.save(task, status, completionNote,
                completionTransition != null ? completionTransition : TaskService.CompletionTransition.REOPEN, boardEffectiveTime);
        int currentIteration = task.getIteration();
        if (status == TaskStatus.COMPLETED && taskTimelines != null) {
            taskTimelines.syncIterationCompletionNote(task.getId(), currentIteration,
                    task.getCompletedAt(), task.getCompletionNote());
        }
        for (MultipartFile f : taskAttachments) {
            if (f != null && !f.isEmpty()) {
                attachments.storeTaskAttachment(task.getId(), currentIteration, f);
            }
        }
        for (Map.Entry<Long, TaskLinkInput> entry : editedLinks.entrySet()) {
            attachments.editTaskLink(task.getId(), entry.getKey(), entry.getValue().label(), entry.getValue().url());
        }
        for (TaskLinkInput link : linksToSave) {
            attachments.addTaskLink(task.getId(), currentIteration, link.label(), link.url());
        }
        for (Long fileId : filesToRemove) {
            attachments.deleteTaskAttachment(task.getId(), fileId);
        }
        for (Long linkId : linksToRemove) {
            attachments.deleteTaskLink(task.getId(), linkId);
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
    public String detail(@PathVariable Long id, @RequestParam(required = false) Integer iteration,
                         @RequestParam(required = false) Long iterationId,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate boardDate,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) java.time.LocalTime asOf,
                         Model model) {
        if (iterationId != null) {
            var linked = tasks.resolveIterationLink(id, iterationId);
            Long owner = linked.getTask().getId();
            if (!owner.equals(id)) {
                return "redirect:/tasks/" + owner + "?iterationId=" + iterationId;
            }
            iteration = linked.getIterationNumber();
        }
        if (boardDate != null && boardDate.isBefore(LocalDate.now())) {
            LocalDateTime cutoff = boardDate.atTime(asOf != null ? asOf : java.time.LocalTime.MAX);
            model.addAttribute("taskBoardCutoff", cutoff);
            model.addAttribute("taskBoardAsOf", asOf);
            tasks.forBoard(boardDate, asOf).stream().filter(card -> card.getId().equals(id)).findFirst()
                    .ifPresent(card -> model.addAttribute("taskBoardSnapshot", card));
        }
        model.addAttribute("pageTitle", "Task details");
        Task task = tasks.get(id);
        model.addAttribute("task", task);
        int selectedIteration = iteration != null && iteration > 0 && iteration <= task.getIteration()
                ? iteration : task.getIteration();
        model.addAttribute("selectedIteration", selectedIteration);
        model.addAttribute("rolloverStopped", tasks.isRolloverStopped(id));
        var storedIterations = tasks.iterationsForTask(id);
        model.addAttribute("archivedIterationNumbers", storedIterations.stream()
                .filter(item -> item.getOriginalIterationNumber() != null)
                .collect(java.util.stream.Collectors.toMap(com.productivity.task.entity.TaskIteration::getIterationNumber,
                        com.productivity.task.entity.TaskIteration::getOriginalIterationNumber)));
        model.addAttribute("iterationIds", storedIterations.stream().collect(
                java.util.stream.Collectors.toMap(com.productivity.task.entity.TaskIteration::getIterationNumber,
                        com.productivity.task.entity.TaskIteration::getId)));
        model.addAttribute("iterationArchives", tasks.iterationArchives(id));
        if (task.getArchivedFromTaskId() != null) {
            tasks.findById(task.getArchivedFromTaskId()).ifPresent(source -> model.addAttribute("archiveSource", source));
        }
        model.addAttribute("rollbackStatuses", task.getStatus() == TaskStatus.COMPLETED
                ? tasks.rollbackTargets(id).stream().map(Enum::name).collect(java.util.stream.Collectors.joining(","))
                : "");
        model.addAttribute("maxDescriptionLength", Task.MAX_DESCRIPTION_LENGTH);

        taskTimelines.populateTaskDetailTimeline(id, selectedIteration, model);
        Map<Integer, LocalDateTime> attachmentIterationStarts = tasks.attachmentIterationStartMap(id);
        attachments.populateTaskDetailModel(id, task.getIteration(), selectedIteration, attachmentIterationStarts, model);
        model.addAttribute("statuses", TaskStatus.values());
        boolean viewingCurrent = selectedIteration == task.getIteration();
        long currentSession = viewingCurrent ? task.getActiveSessionSeconds(LocalDateTime.now()) : 0L;
        long baseLogged = model.getAttribute("viewedTimerLoggedSeconds") instanceof Long secs
                ? secs
                : task.getTotalTimeSpentSeconds();
        model.addAttribute("timerCurrentDisplay", Task.formatTimerDigits(currentSession));
        model.addAttribute("timerTotalDisplay", Task.formatTimerDigits(baseLogged + currentSession));
        model.addAttribute("timerBaseSeconds", baseLogged);
        model.addAttribute("timerPriorSeconds", viewingCurrent ? Math.max(0L, task.getTotalTimeSpentSeconds() - baseLogged) : 0L);
        return "tasks/detail";
    }

    @GetMapping(value = "/{id}/export", produces = "text/csv")
    public ResponseEntity<byte[]> exportTaskCsv(@PathVariable Long id) {
        return downloadExport("task-" + id + ".csv", csvExport.task(id), CSV);
    }

    @GetMapping(value = "/{id}/export.xlsx", produces = XLSX)
    public ResponseEntity<byte[]> exportTaskExcel(@PathVariable Long id) throws IOException {
        return downloadExport("task-" + id + ".xlsx", excelExport.task(id), MediaType.parseMediaType(XLSX));
    }

    private ResponseEntity<byte[]> downloadExport(String filename, byte[] content, MediaType type) {
        if (exportArchive != null) {
            try {
                exportArchive.saveExport(filename, content);
            } catch (IOException ex) {
                LOG.warn("Could not save local export {}", filename, ex);
            }
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(content);
    }

    @PostMapping("/{id}/duplicate")
    public String duplicate(@PathVariable Long id, RedirectAttributes redirect) {
        Task copy = tasks.duplicate(id);
        redirect.addFlashAttribute("success", "Task duplicated");
        return "redirect:/tasks/" + copy.getId();
    }

    @PostMapping("/{id}/rework")
    public String rework(@PathVariable Long id,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate plannedDate,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate deadline,
                         @RequestParam(defaultValue = "") String notes,
                         @RequestParam(required = false) Integer expectedIteration,
                         @RequestParam(required = false) List<MultipartFile> files,
                         @RequestParam(required = false) String linkUrl,
                         @RequestParam(required = false) String linkLabel,
                         HttpServletRequest request,
                         RedirectAttributes redirect) {
        List<MultipartFile> reworkFiles = new ArrayList<>();
        if (request instanceof MultipartHttpServletRequest multipartRequest) {
            multipartRequest.getMultiFileMap().values().forEach(reworkFiles::addAll);
        } else if (files != null) {
            reworkFiles.addAll(files);
        }
        List<TaskLinkInput> linksToSave = collectLinkInputs(request, linkUrl, linkLabel).stream()
                .filter(link -> link.url() != null && !link.url().isBlank())
                .toList();
        try {
            attachments.validateUploadSizes(reworkFiles);
            linksToSave.forEach(link -> attachments.validateLink(link.label(), link.url()));
            Task reworked = executeReworkWrites(id, plannedDate != null ? plannedDate : LocalDate.now(),
                    deadline, notes, reworkFiles, linksToSave, expectedIteration);
            redirect.addFlashAttribute("success", "Task rework started (Iteration " + reworked.getIteration() + "). Previous notes are in iteration history.");
        } catch (IllegalArgumentException | IOException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/tasks/" + id;
    }

    private Task executeReworkWrites(Long id, LocalDate plannedDate, LocalDate deadline, String notes,
                                     List<MultipartFile> reworkFiles, List<TaskLinkInput> linksToSave, Integer expectedIteration) throws IOException {
        if (transactionTemplate == null) {
            return writeRework(id, plannedDate, deadline, notes, reworkFiles, linksToSave, expectedIteration);
        }
        try {
            return transactionTemplate.execute(txStatus -> {
                try {
                    return writeRework(id, plannedDate, deadline, notes, reworkFiles, linksToSave, expectedIteration);
                } catch (IOException ex) {
                    txStatus.setRollbackOnly();
                    throw new java.io.UncheckedIOException(ex);
                }
            });
        } catch (java.io.UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    private Task writeRework(Long id, LocalDate plannedDate, LocalDate deadline, String notes,
                             List<MultipartFile> reworkFiles, List<TaskLinkInput> linksToSave, Integer expectedIteration) throws IOException {
        if (expectedIteration != null && tasks.lockForTimelineEdit(id).getIteration() != expectedIteration) {
            throw new IllegalArgumentException("This task already has a newer iteration. Reload it before starting rework.");
        }
        Task reworked = tasks.startRework(id, plannedDate, deadline, notes);
        for (MultipartFile file : reworkFiles) {
            if (file != null && !file.isEmpty()) {
                attachments.storeTaskAttachment(id, reworked.getIteration(), file);
            }
        }
        for (TaskLinkInput link : linksToSave) {
            attachments.addTaskLink(id, reworked.getIteration(), link.label(), link.url());
        }
        return reworked;
    }

    private static List<TaskLinkInput> collectLinkInputs(HttpServletRequest request, String singleUrl, String singleLabel) {
        List<TaskLinkInput> linkInputs = new ArrayList<>();
        String[] urls = request != null ? request.getParameterValues("linkUrls") : null;
        String[] labels = request != null ? request.getParameterValues("linkLabels") : null;
        if (urls != null) {
            for (int i = 0; i < urls.length; i++) {
                linkInputs.add(new TaskLinkInput(urls[i], labels != null && i < labels.length ? labels[i] : ""));
            }
        }
        if (singleUrl != null && !singleUrl.isBlank()) {
            linkInputs.add(new TaskLinkInput(singleUrl, singleLabel != null ? singleLabel : ""));
        }
        return linkInputs;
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
        int currentIteration = tasks.get(id).getIteration();

        if (status == TaskStatus.COMPLETED) {
            for (MultipartFile f : allFiles) {
                if (f != null && !f.isEmpty()) {
                    try {
                        attachments.storeCompletionAttachment(id, currentIteration, f);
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
                            : null;
                    try {
                        attachments.addTaskLink(id, currentIteration, lbl, u.trim());
                    } catch (IllegalArgumentException ex) {
                        return mutationFailure(id, isAjax, redirect, "Error adding link: " + ex.getMessage());
                    }
                }
            }
        }

        if (isAjax) {
            TaskStatus savedStatus = tasks.get(id).getStatus();
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "id", id,
                    "status", savedStatus.name(),
                    "statusLabel", savedStatus.getLabel()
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

    @PostMapping("/{id}/rollover")
    public String changeRollover(@PathVariable Long id, @RequestParam boolean enabled,
                                 @RequestParam(required = false) String redirectUrl, RedirectAttributes redirect) {
        try {
            tasks.setRolloverEnabled(id, enabled);
            redirect.addFlashAttribute("success", enabled ? "Rollover resumed" : "Task removed from rollover");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:" + SecurityUtils.sanitizeRedirectUrl(redirectUrl, "/tasks/" + id);
    }

    @PostMapping("/{id}/archive")
    public String archive(@PathVariable Long id, RedirectAttributes redirect) {
        tasks.archive(id); redirect.addFlashAttribute("success", "Task archived"); return "redirect:/tasks";
    }

    @PostMapping("/{id}/unarchive")
    public String unarchive(@PathVariable Long id, RedirectAttributes redirect) {
        try {
            tasks.unarchive(id);
            redirect.addFlashAttribute("success", "Task restored from archive");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/tasks/" + id;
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

        com.productivity.framework.port.TaskTrashPort.RestoredTask saved;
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
                    "id", saved.taskId(),
                    "taskId", saved.taskId(),
                    "name", saved.taskName(),
                    "taskName", saved.taskName(),
                    "message", "Task \"" + saved.taskName() + "\" restored successfully"
            ));
        }

        if (redirect != null) {
            redirect.addFlashAttribute("info", "Task \"" + saved.taskName() + "\" restored.");
        }
        return "redirect:/tasks/" + saved.taskId();
    }

    @PostMapping("/{id}/timer/start")
    @ResponseBody
    public ResponseEntity<?> startTimer(@PathVariable Long id, @RequestParam(required = false) String note,
                                        HttpServletRequest request, RedirectAttributes redirect) {
        return runTimerCommand(id, request, redirect, () -> tasks.startTimer(id, note), "started");
    }

    @PostMapping("/{id}/timer/pause")
    @ResponseBody
    public ResponseEntity<?> pauseTimer(@PathVariable Long id, HttpServletRequest request, RedirectAttributes redirect) {
        return runTimerCommand(id, request, redirect, () -> tasks.pauseTimer(id), "paused");
    }

    @PostMapping("/{id}/timer/stop")
    @ResponseBody
    public ResponseEntity<?> stopTimer(@PathVariable Long id, @RequestParam(required = false) String note,
                                       HttpServletRequest request, RedirectAttributes redirect) {
        return runTimerCommand(id, request, redirect, () -> tasks.stopTimer(id, note), "stopped");
    }

    private ResponseEntity<?> runTimerCommand(Long id, HttpServletRequest request, RedirectAttributes redirect,
                                               java.util.function.Supplier<Task> command, String action) {
        try {
            String iteration = request.getParameter("expectedTimerIteration");
            String session = request.getParameter("expectedTimerSession");
            Task task;
            if (transactionTemplate != null && (iteration != null || session != null)) {
                task = transactionTemplate.execute(transaction -> {
                    Task current = tasks.lockForTimelineEdit(id);
                    String currentSession = current.getTimerSessionStartedAt() == null
                            ? "" : current.getTimerSessionStartedAt().toString();
                    if ((iteration != null && !iteration.equals(String.valueOf(current.getIteration())))
                            || (session != null && !session.equals(currentSession))) {
                        throw new IllegalArgumentException("The timer or iteration changed. Refresh the board before trying again.");
                    }
                    return command.get();
                });
            } else {
                task = command.get();
            }
            if (isJsonRequest(request)) return ResponseEntity.ok(timerStatusPayload(task));
            redirect.addFlashAttribute("success", "Timer " + action + " for " + task.getName()
                    + ("stopped".equals(action) ? ". Total time: " + task.getFormattedTotalTime() : ""));
        } catch (IllegalArgumentException ex) {
            if (isJsonRequest(request)) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("success", false, "error", ex.getMessage()));
            }
            redirect.addFlashAttribute("error", ex.getMessage());
        }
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
        return timelineRedirect(request, id, "/tasks/" + id + "#work-session-" + sessionId);
    }

    @PostMapping("/{id}/timer/sessions/{sessionId}/delete")
    public String deleteWorkSession(@PathVariable Long id, @PathVariable Long sessionId,
                                    HttpServletRequest request, RedirectAttributes redirect) {
        tasks.deleteSession(id, sessionId);
        redirect.addFlashAttribute("success", "Work session deleted.");
        return timelineRedirect(request, id, "/tasks/" + id);
    }

    @PostMapping("/{id}/timeline/{activityId}/delete")
    public String deleteTimelineEntry(@PathVariable Long id, @PathVariable Long activityId,
                                      HttpServletRequest request, RedirectAttributes redirect) {
        try {
            tasks.deleteTimelineActivity(id, activityId);
            redirect.addFlashAttribute("success", "Timeline entry deleted.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, id, "/tasks/" + id);
    }

    @PostMapping("/{taskId}/iterations/{iterationNumber}/edit")
    public String updateIterationNote(@PathVariable Long taskId, @PathVariable int iterationNumber,
                                      @RequestParam(required = false) String completionNote,
                                      @RequestParam(required = false) String taskNotes,
                                      HttpServletRequest request, RedirectAttributes redirect) {
        try {
            runIterationWrite(taskId, iterationNumber, request, () -> {
                if (taskNotes != null) {
                    tasks.updateIterationTaskNotes(taskId, iterationNumber, taskNotes);
                } else {
                    LocalDateTime completedAt = tasks.updateIterationCompletionNote(taskId, iterationNumber, completionNote);
                    taskTimelines.syncIterationCompletionNote(taskId, iterationNumber, completedAt, completionNote);
                }
            });
            redirect.addFlashAttribute("success", taskNotes != null ? "Iteration notes updated." : "Iteration completion note updated.");
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId + "?iteration=" + iterationNumber + "#taskNotesTitle");
    }

    @PostMapping("/{taskId}/iterations/{iterationNumber}/attachments")
    public Object uploadIterationAttachments(@PathVariable Long taskId, @PathVariable int iterationNumber,
                                             @RequestParam(required = false) List<MultipartFile> files,
                                             @RequestParam(required = false) List<MultipartFile> file,
                                             HttpServletRequest request, RedirectAttributes redirect) {
        boolean ajax = "XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"));
        String returnTarget = "/tasks/" + taskId + "?iteration=" + iterationNumber + "#taskNotesTitle";
        List<MultipartFile> allFiles = new ArrayList<>();
        if (request instanceof MultipartHttpServletRequest multipartRequest) {
            multipartRequest.getMultiFileMap().values().forEach(allFiles::addAll);
        } else {
            if (files != null) allFiles.addAll(files);
            if (file != null) allFiles.addAll(file);
        }
        int count = 0;
        try {
            attachments.validateUploadSizes(allFiles);
            count = storeIterationAttachmentsAtomically(taskId, iterationNumber, allFiles, request);
            if (ajax) {
                if (count == 0) {
                    return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Choose a file to upload"));
                }
                return ResponseEntity.ok(Map.of("success", true, "redirectUrl", returnTarget));
            }
            if (count > 0) {
                redirect.addFlashAttribute("success", count == 1 ? "Attachment uploaded" : count + " attachments uploaded");
            }
        } catch (IOException | IllegalArgumentException | com.productivity.core.exception.ResourceNotFoundException ex) {
            String error = ex.getMessage() == null ? "Could not save the files." : ex.getMessage();
            if (ajax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "error", error));
            }
            redirect.addFlashAttribute("error", error);
        }
        return timelineRedirect(request, taskId, returnTarget);
    }

    private int storeIterationAttachmentsAtomically(Long taskId, int iterationNumber, List<MultipartFile> allFiles, HttpServletRequest request) throws IOException {
        if (transactionTemplate == null) {
            validateIterationWrite(taskId, iterationNumber, request);
            int count = 0;
            for (MultipartFile f : allFiles) {
                if (f != null && !f.isEmpty()) {
                    attachments.storeTaskAttachment(taskId, iterationNumber, f);
                    count++;
                }
            }
            return count;
        }
        try {
            Integer result = transactionTemplate.execute(txStatus -> {
                try {
                    validateIterationWrite(taskId, iterationNumber, request);
                    int count = 0;
                    for (MultipartFile f : allFiles) {
                        if (f != null && !f.isEmpty()) {
                            attachments.storeTaskAttachment(taskId, iterationNumber, f);
                            count++;
                        }
                    }
                    return count;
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

    @PostMapping("/{taskId}/iterations/{iterationNumber}/links")
    public String addIterationLink(@PathVariable Long taskId, @PathVariable int iterationNumber,
                                   @RequestParam String label, @RequestParam String url,
                                   HttpServletRequest request, RedirectAttributes redirect) {
        try {
            runIterationWrite(taskId, iterationNumber, request,
                    () -> attachments.addTaskLink(taskId, iterationNumber, label, url));
            redirect.addFlashAttribute("success", "Reference link added");
        } catch (IllegalArgumentException | com.productivity.core.exception.ResourceNotFoundException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return timelineRedirect(request, taskId, "/tasks/" + taskId + "?iteration=" + iterationNumber + "#taskNotesTitle");
    }

    @GetMapping("/{taskId}/iterations/{iterationNumber}/deletion-preview")
    @ResponseBody
    public ResponseEntity<?> previewIterationDeletion(@PathVariable Long taskId, @PathVariable int iterationNumber,
                                                       HttpServletRequest request) {
        try {
            validateIterationWrite(taskId, iterationNumber, request);
            Task task = tasks.get(taskId);
            if (task.getIteration() <= 1) throw new IllegalArgumentException("The only iteration cannot be deleted.");
            if (task.getIteration() == iterationNumber && task.getTimerStatus() != TaskTimerStatus.STOPPED) {
                throw new IllegalArgumentException("Stop the timer before reviewing this iteration for deletion.");
            }
            return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                    .body(taskTimelines.previewIterationRemoval(taskId, iterationNumber, true));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/{taskId}/iterations/{iterationNumber}/delete")
    public String deleteIteration(@PathVariable Long taskId, @PathVariable int iterationNumber,
                                  @RequestParam(required = false) String redirectUrl,
                                  HttpServletRequest request, RedirectAttributes redirect) {
        String safeRedirect = SecurityUtils.sanitizeRedirectUrl(redirectUrl, "");
        boolean stayedOnTask = safeRedirect.isEmpty() || safeRedirect.startsWith("/tasks/" + taskId);
        try {
            int remaining = executeDeleteIteration(taskId, iterationNumber, request);
            redirect.addFlashAttribute("success", "Iteration " + iterationNumber + " deleted");
            if (!stayedOnTask) {
                return "redirect:" + safeRedirect;
            }
            return remaining > 1
                    ? "redirect:/tasks/" + taskId + "#taskNotesTitle"
                    : "redirect:/tasks/" + taskId;
        } catch (IllegalArgumentException | IOException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
            return stayedOnTask ? "redirect:/tasks/" + taskId : "redirect:" + safeRedirect;
        }
    }

    private int executeDeleteIteration(Long taskId, int iterationNumber, HttpServletRequest request) throws IOException {
        if (transactionTemplate == null) {
            return performDeleteIteration(taskId, iterationNumber, request);
        }
        try {
            return transactionTemplate.execute(txStatus -> {
                try {
                    return performDeleteIteration(taskId, iterationNumber, request);
                } catch (IOException ex) {
                    txStatus.setRollbackOnly();
                    throw new java.io.UncheckedIOException(ex);
                }
            });
        } catch (java.io.UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    private int performDeleteIteration(Long taskId, int iterationNumber, HttpServletRequest request) throws IOException {
        validateIterationWrite(taskId, iterationNumber, request);
        String preview = request == null ? null : request.getParameter("iterationRemovalRevision");
        if (request != null && (preview != null || request.getParameter("expectedTaskVersion") != null
                || request.getParameter("expectedIterationId") != null)
                && !taskTimelines.previewIterationRemoval(taskId, iterationNumber, true).revision().equals(preview)) {
            throw new IllegalArgumentException("This iteration changed. Review its deletion preview again.");
        }
        return tasks.deleteIteration(taskId, iterationNumber, taskTimelines, attachments);
    }

    private void runIterationWrite(Long taskId, int iteration, HttpServletRequest request, Runnable write) {
        Runnable guarded = () -> {
            validateIterationWrite(taskId, iteration, request);
            write.run();
        };
        if (transactionTemplate == null) guarded.run();
        else transactionTemplate.executeWithoutResult(transaction -> guarded.run());
    }

    private void validateIterationWrite(Long taskId, int iteration, HttpServletRequest request) {
        Task task = tasks.lockForTimelineEdit(taskId);
        if (iteration < 1 || iteration > task.getIteration()) {
            throw new com.productivity.core.exception.ResourceNotFoundException("Iteration not found.");
        }
        String version = request == null ? null : request.getParameter("expectedTaskVersion");
        String iterationId = request == null ? null : request.getParameter("expectedIterationId");
        if (version != null && !version.isBlank() && (task.getUpdatedAt() == null
                || !version.equals(task.getUpdatedAt().toString()))) {
            throw new IllegalArgumentException("This task changed. Reload the iteration before saving.");
        }
        if (iterationId != null && !iterationId.isBlank()) {
            boolean matches = tasks.iterationsForTask(taskId).stream()
                    .anyMatch(item -> item.getIterationNumber() == iteration && iterationId.equals(String.valueOf(item.getId())));
            if (!matches) throw new IllegalArgumentException("This iteration moved or was removed. Reload the task before saving.");
        }
    }

    @GetMapping("/{id}/timer/status")
    @ResponseBody
    public ResponseEntity<?> timerStatus(@PathVariable Long id) {
        Task task = tasks.get(id);
        return ResponseEntity.ok(timerStatusPayload(task));
    }

    @GetMapping("/revision")
    @ResponseBody
    public ResponseEntity<Map<String, String>> taskRevision() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("revision", tasks.workspaceTaskRevision()));
    }

    @GetMapping("/timer/active")
    @ResponseBody
    public ResponseEntity<?> activeTimer(@RequestParam(defaultValue = "false") boolean includeDayTotals,
                                         @RequestParam(defaultValue = "false") boolean includePaused) {
        var activeList = includePaused ? tasks.getOpenTimers() : tasks.getActiveTimers();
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

    private String timelineRedirect(HttpServletRequest request, Long taskId, String fallback) {
        return "redirect:" + SecurityUtils.sanitizeTaskTimelineRedirect(request.getParameter("redirectUrl"), taskId, fallback);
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
        map.put("iteration", task.getIteration());
        map.put("timerSessionStartedAt", task.getTimerSessionStartedAt() == null ? "" : task.getTimerSessionStartedAt().toString());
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
        prepareForm(model, title, null);
    }

    private void prepareForm(Model model, String title, Task existing) {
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
        Task resolved = existing != null ? existing : (id == null ? null : tasks.findById(id).orElse(null));
        if (resolved != null) {
            if (!model.containsAttribute("originalStatus")) {
                model.addAttribute("originalStatus", resolved.getStatus());
            }
            attachments.populateTaskFormModel(id, resolved.getIteration(), tasks.attachmentIterationStartMap(id), model);
        } else {
            attachments.populateTaskFormModel(id, model);
        }
        if (!model.containsAttribute("removeFileIds")) model.addAttribute("removeFileIds", List.of());
        if (!model.containsAttribute("removeLinkIds")) model.addAttribute("removeLinkIds", List.of());
        if (!model.containsAttribute("editedTaskLinks")) model.addAttribute("editedTaskLinks", Map.of());
        if (!model.containsAttribute("taskLinkInputs")) {
            model.addAttribute("taskLinkInputs", List.of(new TaskLinkInput("", "")));
        }
    }
}
