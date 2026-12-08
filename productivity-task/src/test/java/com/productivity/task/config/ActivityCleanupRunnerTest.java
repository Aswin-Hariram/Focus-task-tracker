package com.productivity.task.config;

import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskActivity.Action;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.repository.TaskActivityRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ActivityCleanupRunnerTest {

    @Test
    void deletesDuplicateCreatedAndSpuriousUpdatedEvents() {
        var repository = mock(TaskActivityRepository.class);
        var runner = new ActivityCleanupRunner(repository);

        LocalDateTime now = LocalDateTime.now();
        TaskActivity created1 = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, now, null);
        created1.setId(101L);

        TaskActivity created2 = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, now, null);
        created2.setId(102L);

        TaskActivity updatedSpurious = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.UPDATED, TaskStatus.YET_TO_START, null, now, null);
        updatedSpurious.setId(103L);

        TaskActivity legitimateUpdate = new TaskActivity(10L, "Aswin8055's Org", 1L, "Daily Tasks", "#2563EB",
                Action.UPDATED, TaskStatus.YET_TO_START, null, now.plusHours(1), null);
        legitimateUpdate.setId(104L);

        when(repository.findAllByOrderByIdAsc()).thenReturn(List.of(created1, created2, updatedSpurious, legitimateUpdate));

        runner.run(null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
        verify(repository).deleteAllById(captor.capture());

        List<Long> deletedIds = captor.getValue();
        assertThat(deletedIds).containsExactlyInAnyOrder(102L, 103L);
    }

    @Test
    void doesNothingWhenNoDuplicatesExist() {
        var repository = mock(TaskActivityRepository.class);
        var runner = new ActivityCleanupRunner(repository);

        LocalDateTime now = LocalDateTime.now();
        TaskActivity created = new TaskActivity(10L, "Task A", 1L, "Work", "#2563EB",
                Action.CREATED, TaskStatus.YET_TO_START, null, now.minusDays(1), null);
        created.setId(1L);

        TaskActivity updated = new TaskActivity(10L, "Task A", 1L, "Work", "#2563EB",
                Action.UPDATED, TaskStatus.YET_TO_START, null, now, null);
        updated.setId(2L);

        when(repository.findAllByOrderByIdAsc()).thenReturn(List.of(created, updated));

        runner.run(null);

        verify(repository).findAllByOrderByIdAsc();
        verifyNoMoreInteractions(repository);
    }
}
