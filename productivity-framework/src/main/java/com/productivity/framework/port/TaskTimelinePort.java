package com.productivity.framework.port;

import org.springframework.ui.Model;

/**
 * Collaboration port allowing {@code productivity-task} to populate timeline and progress
 * attributes on task detail pages without creating a cycle to {@code productivity-progress}.
 */
public interface TaskTimelinePort {
    void populateTaskDetailTimeline(Long taskId, Model model);
}
