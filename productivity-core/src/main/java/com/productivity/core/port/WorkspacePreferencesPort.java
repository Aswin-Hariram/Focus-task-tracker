package com.productivity.core.port;

/**
 * Read-only port exposing current workspace UI and upload preferences to the shell.
 */
public interface WorkspacePreferencesPort {
    PreferencesSnapshot currentPreferences();

    record PreferencesSnapshot(
            String themePreference,
            boolean sidebarCollapsed,
            String uiPreferences,
            long maxUploadBytes
    ) {}
}
