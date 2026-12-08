package com.productivity.framework.export;

import com.productivity.framework.security.SecurityUtils;

/**
 * Shared CSV escaping and spreadsheet formula injection neutralization utility.
 */
public final class CsvSanitizer {
    private CsvSanitizer() {}

    public static String escapeAndNeutralize(String value) {
        if (value == null) {
            return "";
        }
        String safe = SecurityUtils.sanitizeCsvCell(value);
        boolean quote = safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r");
        if (!quote) {
            return safe;
        }
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }
}
