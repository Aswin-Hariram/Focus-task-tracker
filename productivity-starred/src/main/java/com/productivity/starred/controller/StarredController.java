package com.productivity.starred.controller;

import com.productivity.category.service.CategoryService;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.framework.security.SecurityUtils;
import com.productivity.starred.service.StarredService;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@ConditionalOnProperty(name = "focus.modules.starred", havingValue = "true", matchIfMissing = true)
public class StarredController {
    private final StarredService starredService;
    private final CategoryService categories;

    public StarredController(StarredService starredService, CategoryService categories) {
        this.starredService = starredService;
        this.categories = categories;
    }

    @GetMapping("/starred")
    public String starred(@RequestParam(required = false) Long category,
                          @RequestParam(required = false) Priority priority,
                          @RequestParam(required = false) TaskStatus status,
                          @RequestParam(required = false, defaultValue = "recent") String sort,
                          @RequestParam(required = false, defaultValue = "list") String view,
                          Model model) {
        List<Task> allStarred = starredService.findAll();
        List<Task> filteredTasks = starredService.find(category, priority, status, sort);

        long inProgressCount = allStarred.stream().filter(t -> t.getStatus() == TaskStatus.IN_PROGRESS).count();
        long completedCount = allStarred.stream().filter(t -> t.getStatus() == TaskStatus.COMPLETED).count();
        long yetToStartCount = allStarred.stream().filter(t -> t.getStatus() == TaskStatus.YET_TO_START).count();
        long blockedCount = allStarred.stream().filter(t -> t.getStatus() == TaskStatus.BLOCKED).count();

        model.addAttribute("pageTitle", "Starred Tasks");
        model.addAttribute("starredTasks", filteredTasks);
        model.addAttribute("allStarredCount", allStarred.size());
        model.addAttribute("inProgressCount", inProgressCount);
        model.addAttribute("completedCount", completedCount);
        model.addAttribute("yetToStartCount", yetToStartCount);
        model.addAttribute("blockedCount", blockedCount);
        model.addAttribute("categories", categories.findActive());
        model.addAttribute("priorities", Priority.values());
        model.addAttribute("statuses", TaskStatus.values());
        model.addAttribute("selectedCategory", category);
        model.addAttribute("selectedPriority", priority);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("sort", sort);
        model.addAttribute("view", "board".equalsIgnoreCase(view) ? "board" : "list");
        return "starred";
    }

    @PostMapping("/starred/{id}/toggle")
    public Object toggle(@PathVariable Long id, HttpServletRequest request, RedirectAttributes redirect) {
        try {
            Task updated = starredService.toggleStar(id);
            if (isAjax(request)) {
                return ResponseEntity.ok(Map.of("id", updated.getId(), "starred", updated.isStarred()));
            }
            redirect.addFlashAttribute("flashMessage", updated.isStarred() ? "Task starred." : "Task removed from starred.");
            return "redirect:" + refererOrStarred(request);
        } catch (ResourceNotFoundException ex) {
            if (isAjax(request)) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "error", ex.getMessage()));
            }
            redirect.addFlashAttribute("error", ex.getMessage());
            return "redirect:" + refererOrStarred(request);
        }
    }

    @PostMapping("/starred/{id}/unstar")
    @ResponseBody
    public Object unstar(@PathVariable Long id, HttpServletRequest request) {
        try {
            Task updated = starredService.unstar(id);
            return ResponseEntity.ok(Map.of("id", updated.getId(), "starred", updated.isStarred()));
        } catch (ResourceNotFoundException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "error", ex.getMessage()));
        }
    }

    private String refererOrStarred(HttpServletRequest request) {
        String referer = request == null ? null : request.getHeader("Referer");
        if (referer != null) {
            try {
                URI uri = URI.create(referer);
                String path = uri.getRawPath();
                if (path != null && !path.isEmpty()) {
                    return SecurityUtils.sanitizeRedirectUrl(path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()), "/starred");
                }
            } catch (IllegalArgumentException ignored) {
                // Fall back to the starred list when the browser sends an invalid referer.
            }
        }
        return "/starred";
    }

    private boolean isAjax(HttpServletRequest request) {
        String requestedWith = request.getHeader("X-Requested-With");
        String accept = request.getHeader("Accept");
        return "XMLHttpRequest".equalsIgnoreCase(requestedWith)
                || (accept != null && accept.contains("application/json"));
    }
}
