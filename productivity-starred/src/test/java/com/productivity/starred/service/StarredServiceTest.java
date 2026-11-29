package com.productivity.starred.service;

import com.productivity.category.entity.Category;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.service.TaskService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StarredServiceTest {

    @Mock
    private TaskService taskService;

    private StarredService service;

    @BeforeEach
    void setUp() {
        service = new StarredService(taskService);
    }

    @Test
    void findFiltersByCategoryPriorityStatusAndSorts() {
        Category cat1 = new Category();
        cat1.setId(1L);
        cat1.setName("Daily Tasks");

        Category cat2 = new Category();
        cat2.setId(2L);
        cat2.setName("Planning");

        Task t1 = new Task();
        t1.setId(1L);
        t1.setName("Learn Mickey framework");
        t1.setCategory(cat1);
        t1.setPriority(Priority.HIGH);
        t1.setStatus(TaskStatus.IN_PROGRESS);
        t1.setDeadline(LocalDate.of(2026, 11, 19));
        t1.setStarred(true);
        t1.setStarredAt(LocalDateTime.of(2026, 11, 27, 1, 0));

        Task t2 = new Task();
        t2.setId(2L);
        t2.setName("Create baseline analyzer");
        t2.setCategory(cat2);
        t2.setPriority(Priority.MEDIUM);
        t2.setStatus(TaskStatus.YET_TO_START);
        t2.setDeadline(LocalDate.of(2026, 11, 21));
        t2.setStarred(true);
        t2.setStarredAt(LocalDateTime.of(2026, 11, 26, 1, 0));

        when(taskService.starred()).thenReturn(List.of(t2, t1));

        List<Task> recent = service.find(null, null, null, "recent");
        assertThat(recent).extracting(Task::getId).containsExactly(1L, 2L);

        List<Task> filtered = service.find(1L, Priority.HIGH, TaskStatus.IN_PROGRESS, "recent");
        assertThat(filtered).hasSize(1);
        assertThat(filtered.get(0).getId()).isEqualTo(1L);
    }

    @Test
    void toggleAndUnstarDelegateToTaskService() {
        service.toggleStar(10L);
        verify(taskService).toggleStar(10L);

        service.unstar(10L);
        verify(taskService).setStarred(10L, false);
    }
}
