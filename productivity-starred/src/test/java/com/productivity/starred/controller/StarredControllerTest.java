package com.productivity.starred.controller;

import com.productivity.category.entity.Category;
import com.productivity.category.service.CategoryService;
import com.productivity.starred.service.StarredService;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ui.ConcurrentModel;
import org.springframework.ui.Model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StarredControllerTest {

    @Mock
    private StarredService starredService;

    @Mock
    private CategoryService categoryService;

    @InjectMocks
    private StarredController controller;

    private Model model;

    @BeforeEach
    void setUp() {
        model = new ConcurrentModel();
    }

    @Test
    void starredRendersViewWithCountsAndCategories() {
        Category cat = new Category();
        cat.setId(1L);
        cat.setName("Daily Tasks");

        Task t1 = new Task();
        t1.setId(1L);
        t1.setName("Learn Mickey framework");
        t1.setStatus(TaskStatus.IN_PROGRESS);
        t1.setPriority(Priority.HIGH);
        t1.setStarred(true);

        Task t2 = new Task();
        t2.setId(2L);
        t2.setName("HRMS Project Planning");
        t2.setStatus(TaskStatus.COMPLETED);
        t2.setPriority(Priority.HIGH);
        t2.setStarred(true);

        when(categoryService.findActive()).thenReturn(List.of(cat));
        when(starredService.findAll()).thenReturn(List.of(t1, t2));
        when(starredService.find(null, null, null, "recent")).thenReturn(List.of(t1, t2));

        String view = controller.starred(null, null, null, "recent", "list", model);
        assertThat(view).isEqualTo("starred");
        assertThat(model.getAttribute("pageTitle")).isEqualTo("Starred Tasks");
        assertThat(model.getAttribute("allStarredCount")).isEqualTo(2);
        assertThat(model.getAttribute("inProgressCount")).isEqualTo(1L);
        assertThat(model.getAttribute("completedCount")).isEqualTo(1L);
        assertThat(model.getAttribute("yetToStartCount")).isEqualTo(0L);
        assertThat(model.getAttribute("categories")).isEqualTo(List.of(cat));
    }
}
