package com.productivity.board.controller;

import com.productivity.board.service.BoardService;
import com.productivity.category.service.CategoryService;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TimerDailySeconds;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.TaskService.CompletionTransition;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@ConditionalOnProperty(name = "focus.modules.board", havingValue = "true", matchIfMissing = true)
public class BoardController {
    private final BoardService board;
    private final CategoryService categories;
    private final TaskService tasks;

    public BoardController(BoardService board, CategoryService categories, TaskService tasks) {
        this.board = board;
        this.categories = categories;
        this.tasks = tasks;
    }

    public String board(LocalDate date, Long category, Model model) {
        return board(date, category, null, model);
    }

    @GetMapping("/board")
    public String board(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                        @RequestParam(required = false) Long category,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) java.time.LocalTime asOf,
                        Model model) {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        LocalDate selected = date == null ? today : date;
        java.time.LocalTime snapshotTime = selected.isBefore(today) ? asOf : null;
        var dayBoard = snapshotTime == null ? board.board(selected, category) : board.board(selected, category, snapshotTime);
        model.addAttribute("boardAsOf", snapshotTime);
        int totalTasks = dayBoard.values().stream().mapToInt(java.util.List::size).sum();
        long completedTasks = dayBoard.getOrDefault(TaskStatus.COMPLETED, java.util.List.of()).stream()
                .filter(task -> task.getStatus() == TaskStatus.COMPLETED).count();
        int completionPct = totalTasks == 0 ? 0 : (int) Math.round(completedTasks * 100.0 / totalTasks);

        List<Task> activeTimers = tasks.getOpenTimers();
        Task activeTimer = activeTimers.isEmpty() ? null : activeTimers.get(0);
        model.addAttribute("boardActiveTimer", activeTimer);
        model.addAttribute("boardActiveTimers", activeTimers);
        model.addAttribute("boardActiveCount", activeTimers.size());

        java.util.List<ActiveBoardTimerView> activeTimerViews = activeTimers.stream().map(t -> {
            long session = t.getActiveSessionSeconds(now);
            long todayBase = tasks.timerDayBaseSeconds(t, today);
            long todaySeconds = todayBase + TimerDailySeconds.onDay(t.getTimerStartedAt(), now, today);
            return new ActiveBoardTimerView(t, session, todaySeconds, todayBase,
                    Task.formatTimerDigits(session), Task.formatTimerDigits(todaySeconds));
        }).toList();
        model.addAttribute("boardActiveTimerViews", activeTimerViews);
        model.addAttribute("boardCombinedClock", Task.formatTimerDigits(
                activeTimerViews.stream().mapToLong(ActiveBoardTimerView::sessionSeconds).sum()));
        ZoneId zone = ZoneId.systemDefault();
        model.addAttribute("timerDayStart", today.atStartOfDay(zone).toInstant().toEpochMilli());
        model.addAttribute("timerNextDayStart", today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());

        java.util.Set<Long> runningIds = activeTimers.stream().map(Task::getId).collect(java.util.stream.Collectors.toSet());
        model.addAttribute("boardTimerCandidates", !selected.equals(today) ? List.of() : dayBoard.entrySet().stream()
                .filter(entry -> entry.getKey() == TaskStatus.IN_PROGRESS)
                .flatMap(entry -> entry.getValue().stream())
                .filter(task -> !runningIds.contains(task.getId()))
                .toList());

        if (activeTimer != null && !activeTimerViews.isEmpty()) {
            ActiveBoardTimerView firstView = activeTimerViews.get(0);
            model.addAttribute("boardActiveSessionSeconds", firstView.sessionSeconds());
            model.addAttribute("boardActiveTodaySeconds", firstView.todaySeconds());
            model.addAttribute("boardActiveClock", firstView.sessionClock());
            model.addAttribute("boardActiveTodayClock", firstView.todayClock());
        }

        model.addAttribute("pageTitle", "Daily board");
        model.addAttribute("selectedDate", selected);
        model.addAttribute("today", today);
        model.addAttribute("selectedCategory", category);
        model.addAttribute("categories", categories.findActive());
        model.addAttribute("board", dayBoard);
        List<Task> cards = dayBoard.values().stream().flatMap(List::stream).toList();
        Map<Long, Integer> displayedIterations = cards.stream().filter(card -> card.getId() != null)
                .collect(java.util.stream.Collectors.toMap(Task::getId, Task::getIteration));
        model.addAttribute("boardIterationIds", displayedIterations.isEmpty() ? Map.of()
                : tasks.boardIterationIds(displayedIterations.keySet(), displayedIterations));
        Map<Long, String> rollbackStatusesByTask = new java.util.HashMap<>();
        Map<Long, String> backwardMoveBlockers = new java.util.HashMap<>();
        Map<Long, Integer> latestIterations = new java.util.HashMap<>();
        if (selected.isBefore(today)) {
            List<Long> ids = cards.stream().map(Task::getId).filter(java.util.Objects::nonNull).toList();
            Map<Long, Task> liveTasks = tasks.findByIds(ids).stream()
                    .collect(java.util.stream.Collectors.toMap(Task::getId, task -> task));
            for (Task card : cards) {
                Task live = liveTasks.get(card.getId());
                if (live == null) continue;
                if (live.getIteration() > card.getIteration()) {
                    latestIterations.put(card.getId(), live.getIteration());
                }
                if (live.getTimerStatus() != TaskTimerStatus.STOPPED) {
                    backwardMoveBlockers.put(card.getId(), "Stop the task timer before changing its past status.");
                }
            }
        } else {
            for (Task task : cards) {
                if (task.getId() != null && task.getStatus() != TaskStatus.YET_TO_START) {
                    rollbackStatusesByTask.put(task.getId(), tasks.boardRollbackTargets(task).stream()
                            .map(TaskStatus::name)
                            .collect(java.util.stream.Collectors.joining(",")));
                }
            }
        }
        model.addAttribute("rollbackStatusesByTask", rollbackStatusesByTask);
        model.addAttribute("backwardMoveBlockers", backwardMoveBlockers);
        model.addAttribute("latestIterations", latestIterations);
        model.addAttribute("statuses", java.util.List.of(TaskStatus.YET_TO_START, TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED));
        model.addAttribute("totalTasks", totalTasks);
        model.addAttribute("completedTasks", completedTasks);
        model.addAttribute("boardCompletionPct", completionPct);
        return "board";
    }

    @PostMapping(path = "/board/tasks/{id}/move", params = {"!date", "!completionTransition"})
    @ResponseBody
    public ResponseEntity<Map<String, Object>> moveTask(
            @PathVariable Long id,
            @RequestParam TaskStatus status,
            @RequestParam(required = false) String completionNote) {
        try {
            tasks.changeBoardStatus(id, status, completionNote);
        } catch (ResourceNotFoundException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "error", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", ex.getMessage()));
        }
        return moved(id, tasks.get(id).getStatus());
    }

    public ResponseEntity<Map<String, Object>> placeTask(
            Long id,
            LocalDate date,
            TaskStatus status,
            Long before,
            Long after,
            CompletionTransition completionTransition) {
        return placeTask(id, date, status, before, after, completionTransition, null, null);
    }

    public ResponseEntity<Map<String, Object>> placeTask(
            Long id, LocalDate date, TaskStatus status, Long before, Long after,
            CompletionTransition completionTransition, String completionNote) {
        return placeTask(id, date, status, before, after, completionTransition, completionNote, null);
    }

    public ResponseEntity<Map<String, Object>> placeTask(
            Long id, LocalDate date, TaskStatus status, Long before, Long after, CompletionTransition transition,
            String completionNote, LocalDateTime recordedAt) {
        return placeTask(id, date, status, before, after, transition, completionNote, recordedAt, null);
    }

    @PostMapping(path = "/board/tasks/{id}/move", params = "date")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> placeTask(
            @PathVariable Long id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam TaskStatus status,
            @RequestParam(required = false) Long before,
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) CompletionTransition completionTransition,
            @RequestParam(required = false) String completionNote,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime recordedAt,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) java.time.LocalTime boardAsOf) {
        try {
            if (boardAsOf != null) {
                tasks.placeOnBoard(id, date, status, before, after, completionTransition, completionNote, recordedAt, boardAsOf);
            } else if (recordedAt != null) {
                tasks.placeOnBoard(id, date, status, before, after, completionTransition, completionNote, recordedAt);
            } else if (completionTransition == null && completionNote == null) {
                tasks.placeOnBoard(id, date, status, before, after);
            } else if (completionNote == null) {
                tasks.placeOnBoard(id, date, status, before, after, completionTransition);
            } else {
                tasks.placeOnBoard(id, date, status, before, after, completionTransition, completionNote, null);
            }
        } catch (ResourceNotFoundException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "error", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", ex.getMessage()));
        }
        return moved(id, tasks.get(id).getStatus());
    }

    private ResponseEntity<Map<String, Object>> moved(Long id, TaskStatus status) {
        return ResponseEntity.ok(Map.of(
                "success", true,
                "id", id,
                "status", status.name(),
                "statusLabel", status.getLabel()
        ));
    }

    public record ActiveBoardTimerView(Task task, long sessionSeconds, long todaySeconds, long todayBaseSeconds, String sessionClock, String todayClock) {}
}
