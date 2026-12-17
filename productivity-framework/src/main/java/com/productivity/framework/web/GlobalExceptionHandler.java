package com.productivity.framework.web;

import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.core.exception.StorageException;
import com.productivity.core.exception.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Shared exception handler rendering JSON error payloads for AJAX/API requests
 * and styled HTML error views for interactive navigation.
 */
@ControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Autowired(required = false)
    private ApplicationContext applicationContext;

    @ExceptionHandler({ResourceNotFoundException.class, NoResourceFoundException.class, NoHandlerFoundException.class})
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Object notFound(Exception exception, HttpServletRequest request, Model model) {
        String message = (exception instanceof ResourceNotFoundException)
                ? exception.getMessage()
                : "The requested page does not exist.";
        if (isAjax(request)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", message));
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
                    .body(Map.of("success", false, "error", exception.getMessage()));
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
                    .body(Map.of("success", false, "error", message));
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
                    .body(Map.of("success", false, "error", exception.getMessage()));
        }
        populateCommon(model, request);
        model.addAttribute("pageTitle", "Storage error");
        model.addAttribute("message", exception.getMessage());
        return "error";
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Void> responseStatus(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).build();
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Object handleException(Exception exception, HttpServletRequest request, Model model) {
        log.error("Unexpected error processing request [{}]: {}",
                request != null ? request.getRequestURI() : "", exception.getMessage(), exception);
        String message = "An unexpected error occurred while processing your request. Please try again or return to dashboard.";
        if (isAjax(request)) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", message));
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
        if (!model.containsAttribute("checkInReminderTime")) {
            model.addAttribute("checkInReminderTime", "");
        }
        if (!model.containsAttribute("checkInReminderEligible")) {
            model.addAttribute("checkInReminderEligible", false);
        }
        if (!model.containsAttribute("checkInReminderDue")) {
            model.addAttribute("checkInReminderDue", false);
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
