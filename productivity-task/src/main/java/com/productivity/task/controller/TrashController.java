package com.productivity.task.controller;

import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.framework.port.TaskTrashPort;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.TrashFileCleanup;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.io.InputStreamResource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.WebUtils;

@Controller
@RequestMapping("/trash")
public class TrashController {
    private static final int PAGE_SIZE = 25;
    private static final String PENDING_PURGE = TrashController.class.getName() + ".pendingPurge";
    private final TaskTrashPort backups;

    private final TrashFileCleanup trashFiles;
    private final TaskService tasks;

    public TrashController(TaskTrashPort backups, TrashFileCleanup trashFiles, TaskService tasks) {
        this.backups = backups;
        this.trashFiles = trashFiles;
        this.tasks = tasks;
    }

    @GetMapping
    public String list(@RequestParam(defaultValue = "") String query,
                       @RequestParam(defaultValue = "newest") String sort,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestParam(defaultValue = "") String category,
                       @RequestParam(defaultValue = "") String status,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       Model model) {
        var entries = backups.deletedTasks();
        String search = query.strip().toLowerCase(Locale.ROOT);
        var matches = new ArrayList<>(entries.stream()
                .filter(entry -> entry.name().toLowerCase(Locale.ROOT).contains(search)
                        || entry.category().toLowerCase(Locale.ROOT).contains(search))
                .filter(entry -> category.isEmpty() || category.equals(entry.category()))
                .filter(entry -> status.isEmpty() || status.equals(entry.status()))
                .filter(entry -> from == null || !entry.deletedAt().toLocalDate().isBefore(from))
                .filter(entry -> to == null || !entry.deletedAt().toLocalDate().isAfter(to))
                .toList());
        switch (sort) {
            case "oldest" -> matches.sort(Comparator.comparing(TaskTrashPort.DeletedTaskSummary::deletedAt)
                    .thenComparing(TaskTrashPort.DeletedTaskSummary::id));
            case "name" -> matches.sort(Comparator.comparing(TaskTrashPort.DeletedTaskSummary::name,
                    String.CASE_INSENSITIVE_ORDER).thenComparing(TaskTrashPort.DeletedTaskSummary::id));
            default -> sort = "newest";
        }
        int pages = Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.max(1, Math.min(page, pages));
        int start = (current - 1) * PAGE_SIZE;
        var metrics = backups.trashMetrics();
        model.addAttribute("pageTitle", "Trash");
        model.addAttribute("query", query.strip());
        model.addAttribute("sort", sort);
        model.addAttribute("page", current);
        model.addAttribute("pages", pages);
        model.addAttribute("trashCount", entries.size());
        model.addAttribute("deletedLast30Days", metrics.deletedLast30Days());
        model.addAttribute("restoredLast30Days", metrics.restoredLast30Days());
        model.addAttribute("permanentlyDeletedCount", metrics.permanentlyDeleted());
        model.addAttribute("categories", entries.stream().map(TaskTrashPort.DeletedTaskSummary::category)
                .filter(name -> !name.isEmpty()).distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList());
        model.addAttribute("statuses", TaskStatus.values());
        model.addAttribute("category", category);
        model.addAttribute("statusFilter", status);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("hasFilters", !category.isEmpty() || !status.isEmpty() || from != null || to != null);
        model.addAttribute("firstResult", start + 1);
        model.addAttribute("lastResult", Math.min(start + PAGE_SIZE, matches.size()));
        model.addAttribute("matchCount", matches.size());
        model.addAttribute("entries", matches.subList(start, Math.min(start + PAGE_SIZE, matches.size())));
        return "tasks/trash";
    }

    @GetMapping("/{id}")
    public String preview(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean panel,
                          @RequestParam(defaultValue = "") String query, Model model, RedirectAttributes redirect,
                          HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "no-store");
        try {
            var item = backups.previewDeletedTask(id);
            if (item != null) {
                model.addAttribute("pageTitle", "Deleted task");
                model.addAttribute("item", item.modelPayload());
                model.addAttribute("query", query);
                var categoryId = item.categoryId();
                model.addAttribute("relatedTasks", categoryId == null ? List.of()
                        : tasks.search(null, categoryId).stream().limit(8).toList());
                var created = item.createdAt();
                var completed = item.lastCompleted();
                if (created != null && completed != null && !completed.isBefore(created)) {
                    Duration elapsed = Duration.between(created, completed);
                    model.addAttribute("duration", elapsed.toDays() > 0
                            ? elapsed.toDays() + " d " + elapsed.toHoursPart() + " hr"
                            : elapsed.toHours() + " hr " + elapsed.toMinutesPart() + " min");
                }
                return panel ? "tasks/trash-preview :: deletedTaskPanel" : "tasks/trash-preview";
            }
            if (panel) throw new ResourceNotFoundException("This task is no longer in Trash.");
            redirect.addFlashAttribute("error", "This task is no longer in Trash.");
        } catch (IOException ex) {
            if (panel) throw ex;
            redirect.addFlashAttribute("error", "Could not read this deleted task.");
        }
        return "redirect:/trash";
    }

    @GetMapping("/{id}/files/{fileId}")
    public ResponseEntity<InputStreamResource> download(@PathVariable Long id, @PathVariable Long fileId)
            throws IOException {
        var file = backups.deletedAttachment(id, fileId);
        if (file == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("Content-Disposition", ContentDisposition.attachment()
                        .filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(file.stream()));
    }

    @GetMapping("/activity")
    public String activity(Model model) {
        model.addAttribute("pageTitle", "Trash activity");
        model.addAttribute("operations", backups.trashOperations());
        model.addAttribute("pendingFiles", trashFiles.pending());
        return "tasks/trash-activity";
    }

    @PostMapping("/{id}/restore")
    public String restore(@PathVariable Long id, @RequestParam(defaultValue = "") String query,
                          @RequestParam(defaultValue = "false") boolean workspace,
                          RedirectAttributes redirect) {
        try {
            var restored = backups.restoreTaskFromTrash(id);
            if (restored != null) {
                redirect.addFlashAttribute("success", "Task restored: " + restored.taskName());
                addRestoreUndo(List.of(restored), query, redirect);
                return workspace ? backToTrash(query, redirect) : "redirect:/tasks/" + restored.taskId();
            }
            redirect.addFlashAttribute("error", "This task is no longer in Trash.");
        } catch (IOException ex) {
            redirect.addFlashAttribute("error", "Could not restore the task and its attachments.");
            if (workspace) redirect.addAttribute("view", id);
        }
        return backToTrash(query, redirect);
    }

    @PostMapping("/restore")
    public String restoreSelected(@RequestParam(required = false) List<Long> ids,
                                  @RequestParam(defaultValue = "") String query, RedirectAttributes redirect) {
        Set<Long> selected = selectedIds(ids);
        if (selected.isEmpty()) {
            redirect.addFlashAttribute("error", "Select tasks to restore.");
            return backToTrash(query, redirect);
        }
        try {
            var restored = backups.restoreDeletedTasks(selected);
            reportBatch("restored", restored.size(), selected.size(), redirect);
            if (!restored.isEmpty()) addRestoreUndo(restored, query, redirect);
        } catch (IOException | IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", "The selected tasks could not be restored. Check that their attachments are available.");
        }
        return backToTrash(query, redirect);
    }

    private void addRestoreUndo(List<TaskTrashPort.RestoredTask> restored, String query, RedirectAttributes redirect) {
        redirect.addFlashAttribute("restoreUndoIds", restored.stream().map(TaskTrashPort.RestoredTask::activityId).toList());
        redirect.addFlashAttribute("restoreUndoQuery", query);
    }

    @PostMapping("/undo-restore")
    public String undoRestore(@RequestParam(required = false) List<Long> activityIds,
                              @RequestParam(defaultValue = "") String query, RedirectAttributes redirect) {
        var selected = selectedIds(activityIds);
        try {
            int count = backups.undoTaskRestores(selected);
            if (count == 0) {
                redirect.addFlashAttribute("error", "This restore can no longer be undone.");
            } else {
                String message = count == 1 ? "Task returned to Trash." : count + " tasks returned to Trash.";
                if (count < selected.size()) message += " Some restores could no longer be undone.";
                redirect.addFlashAttribute("success", message);
            }
        } catch (IOException ex) {
            redirect.addFlashAttribute("error", "Could not return the restored tasks to Trash.");
        }
        return backToTrash(query, redirect);
    }

    @PostMapping("/review")
    public String review(@RequestParam(required = false) List<Long> ids,
                         @RequestParam(defaultValue = "false") boolean all,
                         @RequestParam(defaultValue = "") String query, Model model, RedirectAttributes redirect,
                         HttpSession session) {
        Set<Long> selected = selectedIds(ids);
        var entries = backups.deletedTasks().stream().filter(entry -> all || selected.contains(entry.id())).toList();
        if (entries.isEmpty()) {
            redirect.addFlashAttribute("error", "No selected tasks are available in Trash.");
            return backToTrash(query, redirect);
        }
        model.addAttribute("pageTitle", "Confirm permanent deletion");
        model.addAttribute("entries", entries);
        model.addAttribute("all", all);
        model.addAttribute("query", query);
        String token = UUID.randomUUID().toString();
        Set<Long> reviewed = entries.stream().map(TaskTrashPort.DeletedTaskSummary::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        synchronized (WebUtils.getSessionMutex(session)) {
            session.setAttribute(PENDING_PURGE, new PendingPurge(token, reviewed, Instant.now().plusSeconds(900)));
        }
        model.addAttribute("token", token);
        return "tasks/trash-review";
    }

    @PostMapping("/purge")
    public String purge(@RequestParam(defaultValue = "") String token,
                        @RequestParam(defaultValue = "false") boolean confirmed,
                        @RequestParam(defaultValue = "") String query, RedirectAttributes redirect, HttpSession session) {
        Set<Long> selected = confirmed ? takeReviewedTasks(token, session) : Set.of();
        if (selected.isEmpty()) {
            redirect.addFlashAttribute("error", "Review and confirm the tasks before permanently deleting them.");
            return backToTrash(query, redirect);
        }
        try {
            int removed = backups.purgeSelectedDeletedTasks(selected);
            reportBatch("permanently deleted", removed, selected.size(), redirect);
            if (trashFiles.pending() > 0) {
                redirect.addFlashAttribute("error", "Some attachment files are queued for cleanup. Retry in Trash activity.");
            }
        } catch (IOException | IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", "Could not permanently delete the selected tasks.");
        }
        return backToTrash(query, redirect);
    }

    @PostMapping("/retry-cleanup")
    public String retryCleanup(RedirectAttributes redirect) {
        int remaining = trashFiles.retry();
        if (remaining == 0) {
            redirect.addFlashAttribute("success", "Trash attachment cleanup is complete.");
        } else {
            redirect.addFlashAttribute("error", "Some attachment files are still queued for cleanup.");
        }
        return "redirect:/trash/activity";
    }

    @PostMapping("/reset-permanently-deleted")
    public String resetPermanentlyDeleted(@RequestParam(defaultValue = "") String query,
                                          RedirectAttributes redirect) {
        int previous = backups.resetPermanentlyDeletedCount();
        redirect.addFlashAttribute("success",
                previous == 0 ? "Permanently deleted count is already 0." : "Permanently deleted count reset.");
        return backToTrash(query, redirect);
    }

    private Set<Long> takeReviewedTasks(String token, HttpSession session) {
        synchronized (WebUtils.getSessionMutex(session)) {
            if (session.getAttribute(PENDING_PURGE) instanceof PendingPurge review && review.token().equals(token)) {
                session.removeAttribute(PENDING_PURGE);
                if (Instant.now().isBefore(review.expiresAt())) return review.taskIds();
            }
        }
        return Set.of();
    }

    private record PendingPurge(String token, Set<Long> taskIds, Instant expiresAt)
            implements java.io.Serializable {}

    private Set<Long> selectedIds(List<Long> ids) {
        return ids == null ? Set.of() : new LinkedHashSet<>(ids);
    }

    private void reportBatch(String action, int changed, int requested, RedirectAttributes redirect) {
        if (changed == 0) {
            redirect.addFlashAttribute("error", "The selected tasks are no longer in Trash.");
        } else {
            String message = changed + (changed == 1 ? " task " : " tasks ") + action + ".";
            if (changed < requested) message += " " + (requested - changed) + " already removed from Trash.";
            redirect.addFlashAttribute("success", message);
        }
    }

    private String backToTrash(String query, RedirectAttributes redirect) {
        if (!query.isBlank()) redirect.addAttribute("query", query.strip());
        return "redirect:/trash";
    }
}
