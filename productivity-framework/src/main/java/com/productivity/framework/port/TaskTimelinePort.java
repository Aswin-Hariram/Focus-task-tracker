package com.productivity.framework.port;

import java.io.IOException;
import java.time.LocalDateTime;
import org.springframework.ui.Model;

/**
 * Collaboration port allowing {@code productivity-task} to populate timeline and progress
 * attributes on task detail pages without creating a cycle to {@code productivity-progress}.
 */
public interface TaskTimelinePort {
    void populateTaskDetailTimeline(Long taskId, Model model);

    default void populateTaskDetailTimeline(Long taskId, int selectedIteration, Model model) {
        populateTaskDetailTimeline(taskId, model);
    }

    void deleteIterationProgress(Long taskId, int deletedIteration) throws IOException;

    default void syncIterationCompletionNote(Long taskId, int iterationNumber, LocalDateTime completedAt, String completionNote) {}
}
