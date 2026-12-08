package com.productivity.settingsbackup.controller;

import com.productivity.core.common.UploadLimitProvider;
import com.productivity.settingsbackup.service.WorkspacePreferencesService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@ControllerAdvice(assignableTypes = SettingsController.class)
public class WorkspacePreferencesController {
    private final WorkspacePreferencesService preferences;

    public WorkspacePreferencesController(WorkspacePreferencesService preferences) {
        this.preferences = preferences;
    }

    @ModelAttribute("uploadLimitView")
    public WorkspacePreferencesService.UploadLimitView uploadLimitView(HttpServletRequest request) {
        if (!request.getRequestURI().equals(request.getContextPath() + "/settings")) {
            return WorkspacePreferencesService.describeUploadLimit(UploadLimitProvider.UNLIMITED);
        }
        return WorkspacePreferencesService.describeUploadLimit(preferences.maxUploadBytes());
    }

    @PostMapping("/settings/preferences")
    @ResponseBody
    public ResponseEntity<Void> update(@RequestBody PreferenceUpdate payload) {
        if (payload == null) {
            return ResponseEntity.badRequest().build();
        }
        try {
            preferences.update(payload.themePreference(), payload.sidebarCollapsed(),
                    payload.filterKey(), payload.filterValue());
            if (payload.maxUploadBytes() != null) {
                preferences.updateUploadLimit(payload.maxUploadBytes());
            }
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PostMapping("/settings/upload-limit")
    public String updateUploadLimit(@RequestParam(defaultValue = "unlimited") String mode,
                                    @RequestParam(required = false) String limitValue,
                                    @RequestParam(required = false) String limitUnit,
                                    RedirectAttributes redirect) {
        try {
            long bytes = WorkspacePreferencesService.parseUploadLimitBytes(mode, limitValue, limitUnit);
            preferences.updateUploadLimit(bytes);
            if (bytes <= 0) {
                redirect.addFlashAttribute("success", "Upload limit set to unlimited (no limit).");
            } else {
                redirect.addFlashAttribute("success",
                        "Upload limit set to " + UploadLimitProvider.formatBytes(bytes) + " per file.");
            }
        } catch (IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/settings#application";
    }

    public record PreferenceUpdate(String themePreference, Boolean sidebarCollapsed,
                                   String filterKey, String filterValue, Long maxUploadBytes) {
        public PreferenceUpdate(String themePreference, Boolean sidebarCollapsed,
                                String filterKey, String filterValue) {
            this(themePreference, sidebarCollapsed, filterKey, filterValue, null);
        }
    }
}
