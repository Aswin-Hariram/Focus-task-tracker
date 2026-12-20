package com.productivity.board.service;

import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BoardService {
    private final TaskService tasks;
    private final AttachmentRepository attachmentRepository;
    private final ProgressUpdateRepository progressUpdateRepository;

    @Autowired(required = false)
    private com.productivity.framework.port.TaskTrashPort trash;

    public BoardService(TaskService tasks) {
        this(tasks, null, null);
    }

    @Autowired
    public BoardService(TaskService tasks,
                        @Autowired(required = false) AttachmentRepository attachmentRepository,
                        @Autowired(required = false) ProgressUpdateRepository progressUpdateRepository) {
        this.tasks = tasks;
        this.attachmentRepository = attachmentRepository;
        this.progressUpdateRepository = progressUpdateRepository;
    }

    public Map<TaskStatus, List<Task>> board(LocalDate date, Long categoryId) {
        return board(date, categoryId, null);
    }

    public Map<TaskStatus, List<Task>> board(LocalDate date, Long categoryId, java.time.LocalTime asOf) {
        LocalDate selected = date == null ? LocalDate.now() : date;
        List<Task> source = categoryId != null && selected.isBefore(LocalDate.now())
                ? tasks.forHistoricalBoardCategory(selected, asOf, categoryId)
                : asOf == null ? tasks.forBoard(selected) : tasks.forBoard(selected, asOf);
        List<Task> dayTasks = source.stream()
                .filter(task -> categoryId == null || (task.getCategory() != null && task.getCategory().getId().equals(categoryId)))
                .toList();

        if (trash != null && selected.isBefore(LocalDate.now())) {
            var merged = new java.util.ArrayList<>(dayTasks);
            var ids = dayTasks.stream().map(Task::getId).collect(Collectors.toSet());
            for (var item : trash.historicalBoardCards(selected.atTime(asOf == null ? java.time.LocalTime.MAX : asOf))) {
                if (ids.contains(item.id()) || (categoryId != null && !categoryId.equals(item.categoryId()))) continue;
                var category = new com.productivity.category.entity.Category();
                category.setId(item.categoryId());
                category.setName(item.categoryName());
                category.setColor(item.categoryColor());
                Task card = new Task();
                card.setId(item.id());
                card.setName(item.name());
                card.setCategory(category);
                card.setPriority(com.productivity.task.enums.Priority.valueOf(item.priority()));
                card.setStatus(TaskStatus.valueOf(item.status()));
                card.setPlannedDate(item.plannedDate());
                card.setDeadline(item.deadline());
                card.setIteration(item.iteration());
                card.setTotalTimeSpentSeconds(item.seconds());
                card.setArchived(true);
                card.setTrashedBoardSnapshot(true);
                merged.add(card);
            }
            dayTasks = merged;
        }
        if (categoryId != null) dayTasks = dayTasks.stream().sorted(TaskService.categoryBoardOrder(selected)).toList();
        if (!dayTasks.isEmpty()) {
            if (selected.isBefore(LocalDate.now())) {
                populateHistoricalCounts(dayTasks, selected.atTime(asOf == null ? java.time.LocalTime.MAX : asOf));
            } else {
                populateCounts(dayTasks);
            }
        }
        Map<TaskStatus, List<Task>> board = new EnumMap<>(TaskStatus.class);
        for (TaskStatus status : TaskStatus.values()) {
            if (status.getBoardColumn() != status) continue;
            board.put(status, dayTasks.stream().filter(task -> task.getStatus().getBoardColumn() == status).toList());
        }
        return board;
    }

    private void populateHistoricalCounts(List<Task> cards, java.time.LocalDateTime cutoff) {
        Map<Long, Task> byId = cards.stream().collect(Collectors.toMap(Task::getId, Function.identity()));
        cards.forEach(card -> {
            card.setProgressUpdateCount(0);
            card.setAttachmentCount(0);
        });
        java.util.Set<Long> visibleUpdates = new java.util.HashSet<>();
        if (progressUpdateRepository != null) {
            for (var update : progressUpdateRepository.findByTaskIdInOrderByRecordedAtDesc(byId.keySet())) {
                Task card = byId.get(update.getTask().getId());
                if (update.getIteration() == card.getIteration() && !update.getRecordedAt().isAfter(cutoff)) {
                    visibleUpdates.add(update.getId());
                    card.setProgressUpdateCount(card.getProgressUpdateCount() + 1);
                }
            }
        }
        if (attachmentRepository != null) {
            for (var file : attachmentRepository.findByTaskIdInOrderByCreatedAtDesc(byId.keySet())) {
                Task card = byId.get(file.getTaskId());
                boolean belongs = file.getProgressUpdateId() != null ? visibleUpdates.contains(file.getProgressUpdateId())
                        : file.getIterationNumber() != null ? file.getIterationNumber() == card.getIteration()
                        : card.getIteration() == 1;
                if (belongs && !file.getCreatedAt().isAfter(cutoff)) {
                    card.setAttachmentCount(card.getAttachmentCount() + 1);
                }
            }
        }
    }

    private void populateCounts(List<Task> dayTasks) {
        Map<Long, Task> byId = dayTasks.stream().collect(Collectors.toMap(Task::getId, Function.identity()));
        if (attachmentRepository != null) {
            attachmentRepository.countByTaskIds(byId.keySet()).forEach(count ->
                    byId.get(count.getTaskId()).setAttachmentCount(Math.toIntExact(count.getTotal())));
        }
        if (progressUpdateRepository != null) {
            progressUpdateRepository.countByTaskIds(byId.keySet()).forEach(count ->
                    byId.get(count.getTaskId()).setProgressUpdateCount(Math.toIntExact(count.getTotal())));
        }
    }
}
