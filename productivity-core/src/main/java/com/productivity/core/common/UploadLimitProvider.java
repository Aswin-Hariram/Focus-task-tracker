package com.productivity.core.common;

import java.util.Locale;

@FunctionalInterface
public interface UploadLimitProvider {
    long UNLIMITED = AppConstants.MAX_ATTACHMENT_BYTES;

    /**
     * Returns the maximum allowed file upload size in bytes, or {@code <= 0} for unlimited.
     */
    long maxUploadBytes();

    static String formatBytes(long bytes) {
        if (bytes <= 0) {
            return "No limit";
        }
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        double value = bytes;
        int unitIndex = 0;
        while (value >= 1024.0 && unitIndex < units.length - 1) {
            value /= 1024.0;
            unitIndex++;
        }
        if (unitIndex == 0) {
            return bytes + " B";
        }
        long roundedTenths = Math.round(value * 10.0);
        if (roundedTenths >= 10240 && unitIndex < units.length - 1) {
            value /= 1024.0;
            unitIndex++;
            roundedTenths = Math.round(value * 10.0);
        }
        if (roundedTenths % 10 == 0) {
            return (roundedTenths / 10) + " " + units[unitIndex];
        }
        return String.format(Locale.ROOT, "%.1f %s", roundedTenths / 10.0, units[unitIndex]);
    }
}
