package com.productivity.framework.port;

import java.util.Optional;

/**
 * Narrow SPI port allowing sibling modules to verify task existence and resolve
 * the active iteration without creating a module dependency on {@code productivity-task}.
 */
public interface TaskContextPort {
    Optional<Integer> currentIteration(Long taskId);

    default int lockCurrentIteration(Long taskId) {
        return currentIteration(taskId).orElseThrow(() -> new java.util.NoSuchElementException("Task not found"));
    }
}
