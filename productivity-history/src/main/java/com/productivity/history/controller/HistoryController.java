package com.productivity.history.controller;

import com.productivity.category.service.CategoryService;
import com.productivity.history.service.HistoryService;
import com.productivity.history.service.HistoryService.WorkSummary;
import com.productivity.progress.service.TaskTimelineService;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

@Controller
@ConditionalOnProperty(name = "focus.modules.history", havingValue = "true", matchIfMissing = true)
public class HistoryController {
    private static final int DEFAULT_PAGE_LIMIT = 50;
    private static final int MIN_PAGE_LIMIT = 20;
    private static final int MAX_PAGE_LIMIT = 2000;

    private final HistoryService historyService;
    private final CategoryService categories;
    private final TaskService tasks;
    private final TaskTimelineService taskTimelines;

    public HistoryController(HistoryService historyService,
                             CategoryService categories,
                             TaskService tasks,
                             TaskTimelineService taskTimelines) {
        this.historyService = historyService;
        this.categories = categories;
        this.tasks = tasks;
        this.taskTimelines = taskTimelines;
    }

    public String history(String query,
                          Long category,
                          LocalDate from,
                          LocalDate to,
                          Action action,
                          TaskStatus status,
                          Long event,
                          String tab,
                          String view,
                          String sort,
                          Model model) {
        return history(query, category, from, to, action, status, event, tab, view, sort, DEFAULT_PAGE_LIMIT, model);
    }

    @GetMapping("/history")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public String history(@RequestParam(required = false) String query,
                          @RequestParam(required = false) Long category,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          @RequestParam(required = false) Action action,
                          @RequestParam(required = false) TaskStatus status,
                          @RequestParam(required = false) Long event,
                          @RequestParam(defaultValue = "activity") String tab,
                          @RequestParam(defaultValue = "list") String view,
                          @RequestParam(defaultValue = "newest") String sort,
                          @RequestParam(defaultValue = "50") int limit,
                          Model model) {
        LocalDate today = LocalDate.now();
        if (from == null && to == null) {
            from = today.withDayOfMonth(1);
            to = today.withDayOfMonth(today.lengthOfMonth());
        }
        String search = query == null ? "" : query.strip();
        boolean invalidRange = from != null && to != null && to.isBefore(from);
        LocalDateTime start = from == null ? LocalDate.of(1, 1, 1).atStartOfDay() : from.atStartOfDay();
        LocalDateTime end = (to == null || !to.isBefore(LocalDate.of(9999, 12, 31)))
                ? LocalDate.of(9999, 12, 31).atTime(23, 59, 59, 999_999_999)
                : to.plusDays(1).atStartOfDay();
        List<TaskActivity> matching = invalidRange
                ? List.of()
                : historyService.loadMatchingActivities(search, category, start, end);
        List<TaskActivity> visible = matching.stream()
                .filter(item -> action == null || item.getAction() == action)
                .filter(item -> status == null || item.getStatus() == status)
                .toList();
        if ("timeline".equals(view)) {
            visible = groupConsecutiveSessions(visible);
        }
        boolean oldestFirst = "oldest".equals(sort);
        if (oldestFirst) {
            // Keep deduplication and timeline session group IDs independent of display order.
            visible = new ArrayList<>(visible);
            Collections.reverse(visible);
        }
        int selectedIndex = -1;
        if (event != null) {
            for (int idx = 0; idx < visible.size(); idx++) {
                if (Objects.equals(visible.get(idx).getId(), event)) {
                    selectedIndex = idx;
                    break;
                }
            }
        }
        TaskActivity selected = selectedIndex >= 0
                ? visible.get(selectedIndex)
                : (visible.isEmpty() ? null : visible.get(0));
        int effectiveLimit = Math.max(MIN_PAGE_LIMIT, Math.min(limit, MAX_PAGE_LIMIT));
        if (selectedIndex >= effectiveLimit) {
            effectiveLimit = Math.min(visible.size(), selectedIndex + 1);
        }
        List<TaskActivity> paged = visible.size() > effectiveLimit
                ? visible.subList(0, effectiveLimit)
                : visible;
        if (tasks != null) {
            tasks.populateActivityIterations(paged);
        }
        var groups = paged.stream().collect(Collectors.groupingBy(item -> item.getOccurredAt().toLocalDate(),
                LinkedHashMap::new, Collectors.toList()));

        model.addAttribute("pageTitle", "History");
        model.addAttribute("query", query);
        model.addAttribute("selectedCategory", category);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("action", action);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("actions", Action.values());
        model.addAttribute("actionTabs", List.of(Action.COMPLETED, Action.STATUS_CHANGED, Action.SESSION, Action.CREATED, Action.DELETED));
        model.addAttribute("timeline", "timeline".equals(view));
        model.addAttribute("view", "timeline".equals(view) ? "timeline" : "list");
        model.addAttribute("historySort", oldestFirst ? "oldest" : "newest");
        model.addAttribute("categories", categories.findAll());
        model.addAttribute("historyToday", today);
        model.addAttribute("yesterday", today.minusDays(1));
        model.addAttribute("groups", groups);
        model.addAttribute("earlierCount", paged.stream()
                .filter(item -> item.getOccurredAt().toLocalDate().isBefore(today.minusDays(1))).count());
        model.addAttribute("visibleCount", paged.size());
        model.addAttribute("historyLimit", effectiveLimit);
        if ("timeline".equals(view) && tasks != null) {
            var liveTasks = tasks.findByIds(paged.stream().filter(item -> item.getId() != null && item.getId() > 0)
                            .map(TaskActivity::getTaskId).distinct().toList()).stream()
                    .collect(Collectors.toMap(Task::getId, task -> task));
            var deletable = paged.stream()
                    .filter(item -> item.getId() != null && item.getId() > 0 && liveTasks.containsKey(item.getTaskId()))
                    .filter(item -> item.isTimelineDeletable(liveTasks.get(item.getTaskId())))
                    .map(TaskActivity::getId).collect(Collectors.toSet());
            model.addAttribute("deletableHistoryEntries", deletable);
        }
        model.addAttribute("totalVisibleCount", visible.size());
        model.addAttribute("hasMoreActivities", visible.size() > paged.size());
        model.addAttribute("nextLimit", Math.min(MAX_PAGE_LIMIT, effectiveLimit + DEFAULT_PAGE_LIMIT));
        model.addAttribute("total", matching.size());
        model.addAttribute("completionCount", matching.stream().filter(item -> item.getAction() == Action.COMPLETED)
                .map(TaskActivity::getTaskId).distinct().count());
        WorkSummary work = historyService.summarizeWork(search, category, from, to);
        model.addAttribute("workedTime", work.time());
        model.addAttribute("workedSeconds", work.seconds());
        model.addAttribute("workedDayCount", work.days());
        model.addAttribute("selected", selected);
        model.addAttribute("invalidRange", invalidRange);
        if (invalidRange) {
            model.addAttribute("error", "End date cannot be before the start date");
        }
        if (selected != null) {
            addTaskPanel(model, selected, tab);
        }
        return "history";
    }

    @GetMapping("/history/work-summary")
    @ResponseBody
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkSummary workSummary(@RequestParam(defaultValue = "") String query,
                                   @RequestParam(required = false) Long category,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return historyService.summarizeWork(query.strip(), category, from, to);
    }

    private void addTaskPanel(Model model, TaskActivity selected, String tab) {
        Task selectedTask = tasks == null ? null : tasks.findById(selected.getTaskId()).orElse(null);
        List<TaskActivity> events = historyService.loadTaskPanelEvents(selected, selectedTask);

        if (selectedTask != null) {
            int selectedIteration = tasks.activityIteration(selectedTask, selected);
            model.addAttribute("selectedIteration", selectedIteration);
            model.addAttribute("viewingPastIteration", selectedIteration != selectedTask.getIteration());
        }

        boolean deleted = selectedTask == null && events.stream()
                .filter(item -> item.getAction() == Action.DELETED || item.getAction() == Action.RESTORED)
                .findFirst()
                .map(item -> item.getAction() == Action.DELETED)
                .orElse(false);
        LocalDateTime created = events.stream().filter(item -> item.getAction() == Action.CREATED)
                .map(TaskActivity::getOccurredAt).findFirst().orElse(null);
        LocalDateTime completed = (selectedTask != null && selectedTask.getStatus() != TaskStatus.COMPLETED)
                ? null
                : events.stream().filter(item -> item.getAction() == Action.COMPLETED)
                        .map(TaskActivity::getOccurredAt).findFirst().orElse(null);
        model.addAttribute("tab", switch (tab) {
            case "details", "related" -> tab;
            default -> "activity";
        });
        model.addAttribute("taskEvents", events);
        if (!deleted && selectedTask != null && !"details".equals(tab) && !"related".equals(tab)) {
            model.addAttribute("task", selectedTask);
            model.addAttribute("rollbackStatuses", selectedTask.getStatus() == TaskStatus.COMPLETED
                    ? tasks.rollbackTargets(selectedTask.getId()).stream().map(Enum::name)
                            .collect(java.util.stream.Collectors.joining(","))
                    : "");
            model.addAttribute("taskTimeline", taskTimelines.forTask(selectedTask));
        }
        model.addAttribute("deleted", deleted);
        model.addAttribute("created", created);
        model.addAttribute("completed", completed);
        if (created != null && completed != null && !completed.isBefore(created)) {
            Duration elapsed = Duration.between(created, completed);
            model.addAttribute("duration", elapsed.toDays() > 0
                    ? elapsed.toDays() + " d " + elapsed.toHoursPart() + " hr"
                    : elapsed.toHours() + " hr " + elapsed.toMinutesPart() + " min");
        }
        if ("related".equals(tab)) {
            model.addAttribute("relatedTasks", tasks.search(null, selected.getCategoryId()).stream()
                    .filter(task -> !task.getId().equals(selected.getTaskId())).limit(8).toList());
        }
    }

    List<TaskActivity> deduplicateActivities(List<TaskActivity> items) {
        return historyService.deduplicateActivities(items);
    }

    List<TaskActivity> groupConsecutiveSessions(List<TaskActivity> items) {
        return historyService.groupConsecutiveSessions(items);
    }
}
