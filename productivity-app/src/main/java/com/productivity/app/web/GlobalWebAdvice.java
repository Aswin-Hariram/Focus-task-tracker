package com.productivity.app.web;

import com.productivity.app.service.WorkspacePreferencesService;
import com.productivity.core.common.UploadLimitProvider;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.core.exception.StorageException;
import com.productivity.core.exception.ValidationException;
import com.productivity.core.security.Workspace;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@ControllerAdvice
public class GlobalWebAdvice {

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    @Autowired(required = false)
    private TaskRepository taskRepository;

    @Autowired(required = false)
    private WorkspacePreferencesService workspacePreferences;

    @ModelAttribute
    public void common(Model model, HttpServletRequest request) {
        model.addAttribute("currentPath", request.getRequestURI());
        model.addAttribute("today", LocalDate.now());
        if (applicationContext != null) {
            model.addAttribute("hasBoardModule", applicationContext.containsBean("boardController"));
            model.addAttribute("hasStarredModule", applicationContext.containsBean("starredController"));
            model.addAttribute("hasAnalyticsModule", applicationContext.containsBean("analyticsController"));
            model.addAttribute("hasOverdueModule", applicationContext.containsBean("overdueController"));
            model.addAttribute("hasHistoryModule", applicationContext.containsBean("historyController"));
        }
        if (Boolean.TRUE.equals(request.getAttribute("workspaceActive"))) {
            if (taskRepository != null) {
                List<Task> activeRunningTasks = taskRepository.findByTimerStatusAndArchivedFalse(TaskTimerStatus.RUNNING);
                model.addAttribute("activeRunningTasks", activeRunningTasks);
                model.addAttribute("activeRunningCount", activeRunningTasks.size());
                model.addAttribute("activeTimerTask", activeRunningTasks.isEmpty() ? null : activeRunningTasks.get(0));
            }
            if (workspacePreferences != null) {
                var prefs = workspacePreferences.current();
                model.addAttribute("workspaceTheme", prefs.themePreference());
                model.addAttribute("workspaceSidebarCollapsed", prefs.sidebarCollapsed());
                model.addAttribute("workspaceUiPrefs", prefs.uiPreferences());
                model.addAttribute("workspaceMaxUploadBytes", prefs.maxUploadBytes());
                model.addAttribute("workspaceMaxUploadLabel", UploadLimitProvider.formatBytes(prefs.maxUploadBytes()));
            }
        }
        Object csrfToken = request.getAttribute("_csrf");
        if (csrfToken != null) {
            model.addAttribute("_csrf", csrfToken);
        }
        if (Workspace.current() != null) {
            model.addAttribute("workspaceId", Workspace.current());
        }
    }

    @ExceptionHandler({ResourceNotFoundException.class, NoResourceFoundException.class, NoHandlerFoundException.class})
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Object notFound(Exception exception, HttpServletRequest request, Model model) {
        String message = (exception instanceof ResourceNotFoundException)
                ? exception.getMessage()
                : "The requested page does not exist.";
        if (isAjax(request)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(java.util.Map.of("success", false, "error", message));
        }
        populateCommon(model, request);
        model.addAttribute("pageTitle", "Page not found");
        model.addAttribute("message", message);
        return "error/404";
    }

    @ExceptionHandler({IllegalArgumentException.class, ValidationException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Object badRequest(Exception exception, HttpServletRequest request, Model model) {
        if (isAjax(request)) {
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("success", false, "error", exception.getMessage()));
        }
        populateCommon(model, request);
        model.addAttribute("pageTitle", "Invalid request");
        model.addAttribute("message", exception.getMessage());
        return "error";
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Object fileTooLarge(MaxUploadSizeExceededException exception, HttpServletRequest request, Model model) {
        String message = "The uploaded file exceeds the allowed size limit.";
        if (isAjax(request)) {
            return ResponseEntity.badRequest()
                    .body(java.util.Map.of("success", false, "error", message));
        }
        populateCommon(model, request);
        model.addAttribute("pageTitle", "File too large");
        model.addAttribute("message", message);
        return "error";
    }

    @ExceptionHandler(StorageException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Object storageError(StorageException exception, HttpServletRequest request, Model model) {
        if (isAjax(request)) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of("success", false, "error", exception.getMessage()));
        }
        populateCommon(model, request);
        model.addAttribute("pageTitle", "Storage error");
        model.addAttribute("message", exception.getMessage());
        return "error";
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<Void> responseStatus(org.springframework.web.server.ResponseStatusException exception) {
        return org.springframework.http.ResponseEntity.status(exception.getStatusCode()).build();
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Object handleException(Exception exception, HttpServletRequest request, Model model) {
        org.slf4j.LoggerFactory.getLogger(GlobalWebAdvice.class)
                .error("Unexpected error processing request [{}]: {}", request != null ? request.getRequestURI() : "", exception.getMessage(), exception);
        String message = "An unexpected error occurred while processing your request. Please try again or return to dashboard.";
        if (isAjax(request)) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of("success", false, "error", message));
        }
        populateCommon(model, request);
        model.addAttribute("pageTitle", "Request error");
        model.addAttribute("message", message);
        return "error";
    }

    private static boolean isAjax(HttpServletRequest request) {
        if (request == null) return false;
        String requestedWith = request.getHeader("X-Requested-With");
        if ("XMLHttpRequest".equalsIgnoreCase(requestedWith)) return true;
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains("application/json");
    }

    private void populateCommon(Model model, HttpServletRequest request) {
        if (!model.containsAttribute("currentPath")) {
            model.addAttribute("currentPath", request != null ? request.getRequestURI() : "");
        }
        if (!model.containsAttribute("today")) {
            model.addAttribute("today", LocalDate.now());
        }
        if (applicationContext != null) {
            if (!model.containsAttribute("hasBoardModule")) model.addAttribute("hasBoardModule", applicationContext.containsBean("boardController"));
            if (!model.containsAttribute("hasStarredModule")) model.addAttribute("hasStarredModule", applicationContext.containsBean("starredController"));
            if (!model.containsAttribute("hasAnalyticsModule")) model.addAttribute("hasAnalyticsModule", applicationContext.containsBean("analyticsController"));
            if (!model.containsAttribute("hasOverdueModule")) model.addAttribute("hasOverdueModule", applicationContext.containsBean("overdueController"));
            if (!model.containsAttribute("hasHistoryModule")) model.addAttribute("hasHistoryModule", applicationContext.containsBean("historyController"));
        }
    }
}
