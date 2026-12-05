package com.productivity.category.controller;

import com.productivity.category.dto.request.CategoryRequest;
import com.productivity.category.entity.Category;
import com.productivity.category.service.CategoryService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ui.ConcurrentModel;
import org.springframework.ui.Model;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

@ExtendWith(MockitoExtension.class)
class CategoryControllerTest {

    @Mock
    private CategoryService categoryService;

    @InjectMocks
    private CategoryController controller;

    private Model model;

    @BeforeEach
    void setUp() {
        model = new ConcurrentModel();
    }

    @Test
    void testListCategories() {
        Category active = new Category();
        active.setId(1L);
        active.setName("Active Cat");
        active.setArchived(false);

        Category archived = new Category();
        archived.setId(2L);
        archived.setName("Archived Cat");
        archived.setArchived(true);

        when(categoryService.findAll()).thenReturn(List.of(active, archived));

        String view = controller.list(null, false, "active", "", "list", "asc", 1, model);
        assertThat(view).isEqualTo("categories");
        @SuppressWarnings("unchecked")
        List<Category> list = (List<Category>) model.getAttribute("categories");
        assertThat(list).containsExactly(active);
    }

    @Test
    void testSaveNewCategory() {
        Category newCat = new Category();
        newCat.setName("Personal");
        newCat.setColor("#3B82F6");

        BindingResult result = new BeanPropertyBindingResult(newCat, "categoryForm");
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();

        String view = controller.save(newCat, result, "all", "", "list", "asc", 1, model, redirect);
        assertThat(view).isEqualTo("redirect:/categories");
        verify(categoryService).save(newCat);
        assertThat(redirect.getFlashAttributes()).containsKey("success");
    }

    @Test
    void quickCreateReturnsSavedCategoryForTaskForm() {
        Category saved = new Category();
        saved.setId(7L);
        saved.setName("Research");
        saved.setColor("#2563EB");
        when(categoryService.save(any(Category.class))).thenReturn(saved);

        CategoryRequest request = new CategoryRequest("Research", "#2563EB");
        BindingResult result = new BeanPropertyBindingResult(request, "request");
        ResponseEntity<?> response = controller.quickCreate(request, result);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).usingRecursiveComparison().isEqualTo(
                new com.productivity.category.dto.response.CategoryResponse(7L, "Research", "#2563EB", false, null, null));
    }

    @Test
    void quickCreateAcceptsKnownIconAndRejectsUnknownIcon() {
        when(categoryService.save(any(Category.class))).thenAnswer(inv -> {
            Category c = inv.getArgument(0);
            c.setId(9L);
            return c;
        });

        CategoryRequest valid = new CategoryRequest("Architecture", "#7C3AED", "architecture");
        ResponseEntity<?> ok = controller.quickCreate(valid, new BeanPropertyBindingResult(valid, "request"));
        assertThat(ok.getStatusCode().value()).isEqualTo(200);
        org.mockito.ArgumentCaptor<Category> captor = org.mockito.ArgumentCaptor.forClass(Category.class);
        verify(categoryService).save(captor.capture());
        assertThat(captor.getValue().getIcon()).isEqualTo("architecture");

        CategoryRequest invalid = new CategoryRequest("Architecture", "#7C3AED", "not-an-icon");
        ResponseEntity<?> bad = controller.quickCreate(invalid, new BeanPropertyBindingResult(invalid, "request"));
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void testToggleArchived() {
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();
        String view = controller.toggle(5L, "all", "", "list", "asc", 1, redirect);
        assertThat(view).isEqualTo("redirect:/categories");
        verify(categoryService).toggleArchived(5L);
    }
}
