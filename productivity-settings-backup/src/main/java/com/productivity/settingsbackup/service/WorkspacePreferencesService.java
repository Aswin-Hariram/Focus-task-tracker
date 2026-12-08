package com.productivity.settingsbackup.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.productivity.core.common.UploadLimitProvider;
import com.productivity.core.port.WorkspacePreferencesPort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspacePreferencesService implements UploadLimitProvider, WorkspacePreferencesPort {
    private static final Logger LOG = LoggerFactory.getLogger(WorkspacePreferencesService.class);
    private static final Set<String> VALID_THEMES = Set.of("auto", "light", "dark");
    private static final int MAX_UI_PREFERENCES_LENGTH = 16_384;
    private static final long KB_BYTES = 1024L;
    private static final long MB_BYTES = 1024L * KB_BYTES;
    private static final long GB_BYTES = 1024L * MB_BYTES;
    public static final long MAX_CONFIGURABLE_UPLOAD_BYTES = 100L * GB_BYTES;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public WorkspacePreferencesService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public WorkspacePreferences current() {
        try {
            var rows = jdbc.query(
                    "select theme_preference, sidebar_collapsed, ui_preferences, max_upload_bytes from workspace_settings where id = 1",
                    (rs, rowNum) -> new WorkspacePreferences(
                            normalizeTheme(rs.getString("theme_preference")),
                            rs.getBoolean("sidebar_collapsed"),
                            normalizeUiPreferences(rs.getString("ui_preferences")),
                            normalizeMaxUploadBytes(rs.getObject("max_upload_bytes", Long.class))));
            return rows.isEmpty() ? WorkspacePreferences.defaults() : rows.get(0);
        } catch (DataAccessException ex) {
            LOG.debug("Workspace preferences unavailable, using defaults: {}", ex.getMessage());
            return WorkspacePreferences.defaults();
        }
    }

    @Override
    public PreferencesSnapshot currentPreferences() {
        WorkspacePreferences prefs = current();
        return new PreferencesSnapshot(
                prefs.themePreference(),
                prefs.sidebarCollapsed(),
                prefs.uiPreferences(),
                prefs.maxUploadBytes()
        );
    }

    @Override
    public long maxUploadBytes() {
        return current().maxUploadBytes();
    }

    @Transactional
    public void updateUploadLimit(long maxUploadBytes) {
        ensureSettingsRow();
        long normalized = validateConfiguredUploadBytes(maxUploadBytes);
        jdbc.update("update workspace_settings set max_upload_bytes = ? where id = 1", normalized);
    }

    @Transactional
    public void update(String themePreference, Boolean sidebarCollapsed, String filterKey, String filterValue) {
        ensureSettingsRow();
        if (themePreference != null) {
            jdbc.update("update workspace_settings set theme_preference = ? where id = 1",
                    normalizeTheme(themePreference));
        }
        if (sidebarCollapsed != null) {
            jdbc.update("update workspace_settings set sidebar_collapsed = ? where id = 1", sidebarCollapsed);
        }
        if (filterKey != null) {
            String key = filterKey.strip();
            if (!key.matches("[a-zA-Z0-9_-]{1,64}")) {
                throw new IllegalArgumentException("Invalid filter preference key.");
            }
            updateFilterPreference(key, filterValue);
        }
    }

    @Transactional
    public void restorePreferences(String themePreference, Boolean sidebarCollapsed, String uiPreferences) {
        restorePreferences(themePreference, sidebarCollapsed, uiPreferences, null);
    }

    @Transactional
    public void restorePreferences(String themePreference, Boolean sidebarCollapsed, String uiPreferences,
                                   Long maxUploadBytes) {
        ensureSettingsRow();
        jdbc.update("""
                update workspace_settings
                set theme_preference = ?, sidebar_collapsed = ?, ui_preferences = ?, max_upload_bytes = ?
                where id = 1
                """,
                normalizeTheme(themePreference),
                Boolean.TRUE.equals(sidebarCollapsed),
                normalizeUiPreferences(uiPreferences),
                normalizeMaxUploadBytes(maxUploadBytes));
    }

    private void ensureSettingsRow() {
        Integer count = jdbc.queryForObject("select count(*) from workspace_settings where id = 1", Integer.class);
        if (count == null || count == 0) {
            jdbc.update("insert into workspace_settings (id, demo_seed_disabled) values (1, false)");
        }
    }

    private void updateFilterPreference(String key, String value) {
        String raw = jdbc.query("select ui_preferences from workspace_settings where id = 1 for update",
                rs -> rs.next() ? rs.getString(1) : "{}");
        Map<String, Object> root = parseJsonMap(raw);
        Object filtersObj = root.get("filters");
        Map<String, String> filters = new LinkedHashMap<>();
        if (filtersObj instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (entry.getKey() instanceof String k && entry.getValue() instanceof String v) {
                    filters.put(k, v);
                }
            }
        }
        if (value == null || value.isBlank()) {
            filters.remove(key);
        } else {
            if (value.length() > 4096) {
                throw new IllegalArgumentException("Filter preference exceeds maximum size.");
            }
            filters.put(key, value);
        }
        if (filters.isEmpty()) {
            root.remove("filters");
        } else {
            root.put("filters", filters);
        }
        try {
            String updated = objectMapper.writeValueAsString(root);
            if (updated.length() > MAX_UI_PREFERENCES_LENGTH) {
                throw new IllegalArgumentException("Workspace UI preferences exceed maximum size.");
            }
            jdbc.update("update workspace_settings set ui_preferences = ? where id = 1", updated);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Could not save workspace preferences.", ex);
        }
    }

    public static String normalizeTheme(String value) {
        if (value == null) return "auto";
        String normalized = value.strip().toLowerCase();
        return VALID_THEMES.contains(normalized) ? normalized : "auto";
    }

    private String normalizeUiPreferences(String raw) {
        if (raw == null || raw.isBlank()) return "{}";
        try {
            var node = objectMapper.readTree(raw);
            if (node instanceof ObjectNode) {
                String serialized = objectMapper.writeValueAsString(node);
                return serialized.length() <= MAX_UI_PREFERENCES_LENGTH ? serialized : "{}";
            }
        } catch (Exception ignored) {
            // Fall back to empty preferences JSON if corrupted.
        }
        return "{}";
    }

    private Map<String, Object> parseJsonMap(String raw) {
        if (raw == null || raw.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Object> parsed = objectMapper.readValue(raw, new TypeReference<>() {});
            return parsed == null ? new LinkedHashMap<>() : new LinkedHashMap<>(parsed);
        } catch (Exception ex) {
            return new LinkedHashMap<>();
        }
    }

    public static long parseUploadLimitBytes(String mode, String rawValue, String rawUnit) {
        if (mode == null || mode.isBlank() || "unlimited".equalsIgnoreCase(mode.strip())) {
            return UploadLimitProvider.UNLIMITED;
        }
        if (!"limited".equalsIgnoreCase(mode.strip())) {
            throw new IllegalArgumentException("Choose Unlimited or Set maximum file size.");
        }
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalArgumentException("Enter a maximum file size or choose Unlimited.");
        }
        BigDecimal numeric;
        try {
            numeric = new BigDecimal(rawValue.strip());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Enter a valid number for the upload limit.");
        }
        if (numeric.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Upload limit must be greater than zero.");
        }
        String unit = rawUnit == null || rawUnit.isBlank() ? "MB" : rawUnit.strip().toUpperCase(Locale.ROOT);
        long multiplier = switch (unit) {
            case "B" -> 1L;
            case "KB" -> KB_BYTES;
            case "MB" -> MB_BYTES;
            case "GB" -> GB_BYTES;
            default -> throw new IllegalArgumentException("Choose KB, MB, or GB for the upload limit unit.");
        };
        BigDecimal totalBytes = numeric.multiply(BigDecimal.valueOf(multiplier)).setScale(0, RoundingMode.HALF_UP);
        if (totalBytes.compareTo(BigDecimal.ONE) < 0
                || totalBytes.compareTo(BigDecimal.valueOf(MAX_CONFIGURABLE_UPLOAD_BYTES)) > 0) {
            throw new IllegalArgumentException("Upload limit must be between 1 B and 100 GB.");
        }
        return totalBytes.longValueExact();
    }

    public static UploadLimitView describeUploadLimit(long maxUploadBytes) {
        long normalized = normalizeMaxUploadBytes(maxUploadBytes);
        if (normalized <= 0) {
            return new UploadLimitView(false, UploadLimitProvider.UNLIMITED, "No limit", "", "MB");
        }
        if (normalized < KB_BYTES) {
            return new UploadLimitView(true, normalized, normalized + " B", Long.toString(normalized), "B");
        }
        String unit;
        long divisor;
        if (normalized >= GB_BYTES && (normalized % GB_BYTES == 0 || (normalized * 10L) % GB_BYTES == 0)) {
            unit = "GB";
            divisor = GB_BYTES;
        } else if (normalized >= MB_BYTES && (normalized % MB_BYTES == 0 || (normalized * 10L) % MB_BYTES == 0)) {
            unit = "MB";
            divisor = MB_BYTES;
        } else if (normalized >= GB_BYTES) {
            unit = "GB";
            divisor = GB_BYTES;
        } else if (normalized >= MB_BYTES) {
            unit = "MB";
            divisor = MB_BYTES;
        } else {
            unit = "KB";
            divisor = KB_BYTES;
        }
        String value = BigDecimal.valueOf(normalized)
                .divide(BigDecimal.valueOf(divisor), 3, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
        return new UploadLimitView(true, normalized, UploadLimitProvider.formatBytes(normalized), value, unit);
    }

    private static long validateConfiguredUploadBytes(long maxUploadBytes) {
        if (maxUploadBytes <= 0) {
            return UploadLimitProvider.UNLIMITED;
        }
        if (maxUploadBytes > MAX_CONFIGURABLE_UPLOAD_BYTES) {
            throw new IllegalArgumentException("Upload limit must be 100 GB or less.");
        }
        return maxUploadBytes;
    }

    private static long normalizeMaxUploadBytes(Long maxUploadBytes) {
        if (maxUploadBytes == null || maxUploadBytes <= 0) {
            return UploadLimitProvider.UNLIMITED;
        }
        return Math.min(maxUploadBytes, MAX_CONFIGURABLE_UPLOAD_BYTES);
    }

    public record UploadLimitView(boolean limited, long bytes, String label, String value, String unit) {}

    public record WorkspacePreferences(String themePreference, boolean sidebarCollapsed, String uiPreferences,
                                       long maxUploadBytes) {
        public WorkspacePreferences(String themePreference, boolean sidebarCollapsed, String uiPreferences) {
            this(themePreference, sidebarCollapsed, uiPreferences, UploadLimitProvider.UNLIMITED);
        }

        public static WorkspacePreferences defaults() {
            return new WorkspacePreferences("auto", false, "{}", UploadLimitProvider.UNLIMITED);
        }
    }
}
