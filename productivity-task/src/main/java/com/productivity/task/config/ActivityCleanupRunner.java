package com.productivity.task.config;

import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.repository.TaskActivityRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ActivityCleanupRunner implements ApplicationRunner {
    private final TaskActivityRepository activityRepository;

    public ActivityCleanupRunner(TaskActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (activityRepository == null) return;
        List<TaskActivity> all = activityRepository.findAllByOrderByIdAsc();
        if (all.isEmpty()) return;

        Map<Long, List<LocalDateTime>> createdTimes = new HashMap<>();
        for (TaskActivity item : all) {
            if (item.getAction() == Action.CREATED && item.getOccurredAt() != null) {
                createdTimes.computeIfAbsent(item.getTaskId(), k -> new ArrayList<>()).add(item.getOccurredAt());
            }
        }

        List<Long> idsToDelete = new ArrayList<>();
        List<TaskActivity> seenCreated = new ArrayList<>();
        for (TaskActivity item : all) {
            if (item.getAction() == Action.CREATED) {
                boolean duplicate = seenCreated.stream().anyMatch(prev ->
                        Objects.equals(prev.getTaskId(), item.getTaskId()) &&
                        prev.getOccurredAt() != null && item.getOccurredAt() != null &&
                        Math.abs(Duration.between(prev.getOccurredAt(), item.getOccurredAt()).toSeconds()) <= 3);
                if (duplicate) {
                    idsToDelete.add(item.getId());
                } else {
                    seenCreated.add(item);
                }
            } else if (item.getAction() == Action.UPDATED && item.getOccurredAt() != null) {
                List<LocalDateTime> creates = createdTimes.get(item.getTaskId());
                if (creates != null && creates.stream().anyMatch(t ->
                        Math.abs(Duration.between(t, item.getOccurredAt()).toSeconds()) <= 3)) {
                    idsToDelete.add(item.getId());
                }
            }
        }

        if (!idsToDelete.isEmpty()) {
            activityRepository.deleteAllById(idsToDelete);
        }
    }
}
