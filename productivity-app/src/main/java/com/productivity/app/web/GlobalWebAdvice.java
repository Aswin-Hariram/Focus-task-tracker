package com.productivity.app.web;

import com.productivity.core.common.BuiltInHolidays;
import com.productivity.core.common.UploadLimitProvider;
import com.productivity.core.port.WorkspacePreferencesPort;
import com.productivity.core.security.Workspace;
import com.productivity.settingsbackup.controller.FocusStorageController;
import com.productivity.task.entity.Task;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.WorkCalendar;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
public class GlobalWebAdvice {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired(required = false)
    private TaskRepository taskRepository;

    @Autowired(required = false)
    private WorkspacePreferencesPort workspacePreferences;

    @Autowired
    private TaskService tasks;

    @Autowired
    private WorkCalendar workCalendar;

    @ModelAttribute
    public void common(Model model, HttpServletRequest request) {
        var now = java.time.ZonedDateTime.now();
        LocalDate today = now.toLocalDate();
        model.addAttribute("checkInNextDay", today.plusDays(1).atStartOfDay(now.getZone()).toInstant().toEpochMilli());
        model.addAttribute("currentPath", request.getRequestURI());
        model.addAttribute("localStorageAccess", FocusStorageController.isLocal(request));
        model.addAttribute("today", today);
        model.addAttribute("builtInHolidayDates", BuiltInHolidays.ISO_DATES);
        model.addAttribute("todayCheckIn", null);
        model.addAttribute("checkInReminderTime", "");
        model.addAttribute("checkInReminderEligible", false);
        model.addAttribute("checkInReminderDue", false);
        model.addAttribute("workLocationChoices", WorkCalendar.Location.values());
        if (applicationContext != null) {
            model.addAttribute("hasBoardModule", applicationContext.containsBean("boardController"));
            model.addAttribute("hasStarredModule", applicationContext.containsBean("starredController"));
            model.addAttribute("hasAnalyticsModule", applicationContext.containsBean("analyticsController"));
            model.addAttribute("hasOverdueModule", applicationContext.containsBean("overdueController"));
            model.addAttribute("hasHistoryModule", applicationContext.containsBean("historyController"));
        }
        if (Boolean.TRUE.equals(request.getAttribute("workspaceActive"))) {
            String accept = request.getHeader("Accept");
            if ("GET".equals(request.getMethod()) && (accept == null || accept.contains("text/html"))) {
                model.addAttribute("taskRevision", tasks.workspaceTaskRevision());
                workCalendar.autoCheckOutOverdue(today, now.toLocalTime(), now.getZone());
                var coStatus = workCalendar.checkOutStatus(today, now.toLocalTime(), now.getZone());
                model.addAttribute("canCheckOut", coStatus.canCheckOut());
                model.addAttribute("canReCheckIn", coStatus.canReCheckIn());
                model.addAttribute("checkOutReminderDue", coStatus.reminderDue());
                model.addAttribute("workspaceHolidayDates", workCalendar.holidayDetails().stream()
                        .map(day -> (day.optional() ? "?" : "") + day.date())
                        .collect(java.util.stream.Collectors.joining(" ")));
            }
            model.addAttribute("workLocationChoices", workCalendar.locationChoices());
            model.addAttribute("todayCheckIn", workCalendar.locations(today, today).get(today));
            var reminder = workCalendar.checkInReminder(today, now.toLocalTime());
            if (reminder != null) {
                model.addAttribute("checkInReminderTime", reminder.time());
                model.addAttribute("checkInReminderEligible", reminder.eligible());
                model.addAttribute("checkInReminderDue", reminder.due());
            }
            if (taskRepository != null) {
                List<Task> activeRunningTasks = taskRepository.findByTimerStatusAndArchivedFalse(TaskTimerStatus.RUNNING);
                model.addAttribute("activeRunningTasks", activeRunningTasks);
                model.addAttribute("activeRunningCount", activeRunningTasks.size());
                model.addAttribute("activeTimerTask", activeRunningTasks.isEmpty() ? null : activeRunningTasks.get(0));
            }
            if (workspacePreferences != null) {
                var prefs = workspacePreferences.currentPreferences();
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
}
