package com.productivity.category.controller;

import com.productivity.category.entity.Category;
import com.productivity.category.entity.CategoryIcon;
import com.productivity.category.dto.request.CategoryRequest;
import com.productivity.category.dto.response.CategoryResponse;
import com.productivity.category.service.CategoryService;
import com.productivity.core.exception.ResourceNotFoundException;
import jakarta.validation.Valid;
import java.util.Comparator;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/categories")
public class CategoryController {
    private static final int PAGE_SIZE = 6;
    private final CategoryService categories;
    public CategoryController(CategoryService categories) { this.categories = categories; }

    @ModelAttribute("categoryIcons")
    public CategoryIcon[] categoryIcons() { return CategoryIcon.values(); }

    @GetMapping
    public String list(@RequestParam(required = false) Long edit,
                       @RequestParam(defaultValue = "false") boolean create,
                       @RequestParam(defaultValue = "all") String filter,
                       @RequestParam(defaultValue = "") String query,
                       @RequestParam(defaultValue = "list") String view,
                       @RequestParam(defaultValue = "asc") String sort,
                       @RequestParam(defaultValue = "1") int page,
                       Model model) {
        Category form = new Category();
        if (edit != null) {
            try {
                form = categories.get(edit);
            } catch (ResourceNotFoundException ignored) {
                // A stale edit link still opens the category list.
            }
        }
        model.addAttribute("categoryForm", form);
        model.addAttribute("showCategoryDialog", create || form.getId() != null);
        populateList(model, filter, query, view, sort, page);
        return "categories";
    }

    @PostMapping
    public String save(@Valid @ModelAttribute("categoryForm") Category category, BindingResult result,
                       @RequestParam(defaultValue = "all") String filter,
                       @RequestParam(defaultValue = "") String query,
                       @RequestParam(defaultValue = "list") String view,
                        @RequestParam(defaultValue = "asc") String sort,
                       @RequestParam(defaultValue = "1") int page,
                       Model model, RedirectAttributes redirect) {
        if (category.getIcon() != null && category.getIcon().isBlank()) {
            category.setIcon(null);
        }
        if (category.getIcon() != null && !CategoryIcon.isKnown(category.getIcon())) {
            result.rejectValue("icon", "unknown", "Choose an icon from the category icon pack");
        }
        if (!result.hasErrors()) {
            try {
                if (category.getId() != null) {
                    categories.update(category.getId(), category.getName(), category.getColor(), category.getIcon());
                    redirect.addFlashAttribute("success", "Category updated");
                } else {
                    categories.save(category);
                    redirect.addFlashAttribute("success", "Category saved");
                }
                return redirectToList(filter, query, view, sort, page, redirect);
            } catch (IllegalArgumentException ex) {
                result.rejectValue("name", "duplicate", ex.getMessage());
            } catch (DataIntegrityViolationException ex) {
                result.rejectValue("name", "duplicate", "A category with this name already exists");
            }
        }
        model.addAttribute("showCategoryDialog", true);
        populateList(model, filter, query, view, sort, page);
        return "categories";
    }

    @PostMapping("/quick-create")
    @ResponseBody
    public ResponseEntity<?> quickCreate(@Valid @RequestBody CategoryRequest request, BindingResult result) {
        if (result.hasErrors()) {
            String message = result.getFieldErrors().stream()
                    .findFirst()
                    .map(error -> error.getDefaultMessage())
                    .orElse("Check the category details and try again.");
            return ResponseEntity.badRequest().body(Map.of("error", message));
        }

        if (request.icon() != null && !request.icon().isBlank() && !CategoryIcon.isKnown(request.icon())) {
            return ResponseEntity.badRequest().body(Map.of("error", "Choose an icon from the category icon pack"));
        }

        Category category = new Category();
        category.setName(request.name());
        category.setColor(request.color());
        if (request.icon() != null && !request.icon().isBlank()) {
            category.setIcon(request.icon());
        }
        try {
            return ResponseEntity.ok(CategoryResponse.from(categories.save(category)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        } catch (DataIntegrityViolationException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "A category with this name already exists"));
        }
    }

    @PostMapping("/{id}/toggle")
    public String toggle(@PathVariable Long id,
                         @RequestParam(defaultValue = "all") String filter,
                         @RequestParam(defaultValue = "") String query,
                         @RequestParam(defaultValue = "list") String view,
                         @RequestParam(defaultValue = "asc") String sort,
                         @RequestParam(defaultValue = "1") int page,
                         RedirectAttributes redirect) {
        categories.toggleArchived(id);
        redirect.addFlashAttribute("success", "Category status updated");
        return redirectToList(filter, query, view, sort, page, redirect);
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable Long id,
                         @RequestParam(defaultValue = "all") String filter,
                         @RequestParam(defaultValue = "") String query,
                         @RequestParam(defaultValue = "list") String view,
                          @RequestParam(defaultValue = "asc") String sort,
                         @RequestParam(defaultValue = "1") int page,
                         RedirectAttributes redirect) {
        categories.get(id);
        boolean deleted;
        try {
            deleted = categories.deleteUnused(id);
        } catch (DataIntegrityViolationException ex) {
            deleted = false;
        }
        if (deleted) {
            redirect.addFlashAttribute("success", "Category deleted");
        } else {
            redirect.addFlashAttribute("error", "Only unused categories can be deleted");
        }
        return redirectToList(filter, query, view, sort, page, redirect);
    }

    private void populateList(Model model, String filter, String query, String view, String sort, int page) {
        List<Category> all = categories.findAll();
        var taskCounts = categories.taskCounts();
        String status = "active".equalsIgnoreCase(filter) ? "active" : "archived".equalsIgnoreCase(filter) ? "archived" : "all";
        String search = query.strip().toLowerCase(Locale.ROOT);
        boolean descending = "desc".equals(sort);
        Comparator<Category> byName = Comparator.comparing(Category::getName, String.CASE_INSENSITIVE_ORDER);
        List<Category> matches = all.stream()
                .filter(category -> status.equals("all") || category.isArchived() == status.equals("archived"))
                .filter(category -> category.getName().toLowerCase(Locale.ROOT).contains(search))
                .sorted(descending ? byName.reversed() : byName)
                .toList();
        int pages = Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Math.max(1, Math.min(page, pages));
        int first = (current - 1) * PAGE_SIZE;
        int last = Math.min(first + PAGE_SIZE, matches.size());
        long archived = all.stream().filter(Category::isArchived).count();

        model.addAttribute("pageTitle", "Categories");
        model.addAttribute("categories", matches.subList(first, last));
        model.addAttribute("categoryTaskCounts", taskCounts);
        model.addAttribute("totalCategories", all.size());
        model.addAttribute("activeCategories", all.size() - archived);
        model.addAttribute("archivedCategories", archived);
        model.addAttribute("filter", status);
        model.addAttribute("query", query);
        model.addAttribute("view", "grid".equals(view) ? "grid" : "list");
        model.addAttribute("page", current);
        model.addAttribute("sort", descending ? "desc" : "asc");
        model.addAttribute("pageCount", pages);
        model.addAttribute("firstPageLink", Math.max(1, current - 2));
        model.addAttribute("lastPageLink", Math.min(pages, current + 2));
        model.addAttribute("firstCategory", matches.isEmpty() ? 0 : first + 1);
        model.addAttribute("lastCategory", last);
        model.addAttribute("matchingCategories", matches.size());
    }

    private String redirectToList(String filter, String query, String view, String sort, int page, RedirectAttributes redirect) {
        if (!"all".equals(filter)) redirect.addAttribute("filter", filter);
        if (!query.isBlank()) redirect.addAttribute("query", query);
        if ("grid".equals(view)) redirect.addAttribute("view", view);
        if ("desc".equals(sort)) redirect.addAttribute("sort", sort);
        if (page > 1) redirect.addAttribute("page", page);
        return "redirect:/categories";
    }
}
