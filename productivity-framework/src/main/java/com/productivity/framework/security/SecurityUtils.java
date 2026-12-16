package com.productivity.framework.security;

import com.productivity.core.common.AppConstants;
import com.productivity.core.exception.StorageException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * Centralized security utilities implementing path traversal protection,
 * open-redirect validation, upload type/extension checks, and CSV sanitization.
 */
public final class SecurityUtils {

    private static final Map<String, Set<String>> ALLOWED_EXTENSIONS = Map.of(
            "application/pdf", Set.of(".pdf"),
            "image/png", Set.of(".png"),
            "image/jpeg", Set.of(".jpg", ".jpeg"),
            "text/plain", Set.of(".txt"),
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", Set.of(".docx")
    );

    private SecurityUtils() {}

    /**
     * Prevents CSV / Spreadsheet Formula Injection (CWE-1236) via XML policy regex 'csv-formula-injection'.
     */
    public static String sanitizeCsvCell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (SecurityPolicyRegistry.getInstance().matchesRegex("csv-formula-injection", value)) {
            return "'" + value;
        }
        return value;
    }

    /**
     * Prevents Open Redirect vulnerabilities using XML regex rule 'safe-redirect'.
     */
    public static String sanitizeRedirectUrl(String url, String defaultUrl) {
        if (url == null || url.isBlank()) {
            return defaultUrl;
        }
        String trimmed = url.trim();
        if (!SecurityPolicyRegistry.getInstance().matchesRegex("safe-redirect", trimmed)) {
            return defaultUrl;
        }
        if (trimmed.indexOf('\r') != -1 || trimmed.indexOf('\n') != -1) {
            return defaultUrl;
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.isAbsolute() || uri.getHost() != null || uri.getAuthority() != null) {
                return defaultUrl;
            }
            String path = uri.getPath();
            if (path == null || !path.startsWith("/")) {
                return defaultUrl;
            }
            return trimmed;
        } catch (IllegalArgumentException e) {
            return defaultUrl;
        }
    }

    /**
     * Validates return URLs for task detail, iteration, and history timeline actions.
     */
    public static String sanitizeTaskTimelineRedirect(String target, Long taskId, String fallback) {
        if (target == null || target.isBlank()) {
            return fallback;
        }
        String trimmed = target.trim();
        if (trimmed.indexOf('\r') != -1 || trimmed.indexOf('\n') != -1 || trimmed.indexOf('\0') != -1
                || !trimmed.startsWith("/") || trimmed.startsWith("//") || trimmed.startsWith("/\\")) {
            return fallback;
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.isAbsolute() || uri.getRawAuthority() != null) {
                return fallback;
            }
            String rawPath = uri.getRawPath();
            if (rawPath == null || hasUnsafePathSequences(rawPath)) {
                return fallback;
            }
            String rawFragment = uri.getRawFragment();
            if ("/history".equals(rawPath) && (rawFragment == null || "history-task".equals(rawFragment))) {
                return uri.toASCIIString();
            }
            if (taskId != null && ("/tasks/" + taskId).equals(rawPath)) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException ignored) {
            // Invalid return URLs fall back to the caller-supplied target.
        }
        return fallback;
    }

    /**
     * Verifies that a resolved path remains strictly within the intended root directory.
     */
    public static Path validatePathWithinRoot(Path targetPath, Path rootDir) {
        Path normalizedTarget = targetPath.toAbsolutePath().normalize();
        Path normalizedRoot = rootDir.toAbsolutePath().normalize();
        if (!normalizedTarget.startsWith(normalizedRoot)) {
            throw new StorageException("Path traversal attempt detected: " + targetPath);
        }
        return normalizedTarget;
    }

    /**
     * Sanitizes filenames for safe use in HTTP Content-Disposition headers and storage.
     */
    public static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "attachment";
        }
        String path = filename.replace('\\', '/').replaceFirst("/+\\z", "");
        String base = path.substring(path.lastIndexOf('/') + 1);
        String cleaned = base.replaceAll("[\"<>:;|?*\\x00-\\x1f\\x7f]", "_")
                .trim().replaceFirst("[. ]+$", "");
        if (cleaned.isEmpty()) {
            return "attachment";
        }
        if (cleaned.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]) *(\\..*)?")) {
            return "_" + cleaned;
        }
        return cleaned;
    }

    /**
     * Validates that the file extension matches the declared MIME type.
     */
    public static void validateExtensionMatchesContentType(String originalFilename, String contentType) {
        if (contentType == null || !AppConstants.ALLOWED_ATTACHMENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("File type is not supported");
        }
        if (originalFilename == null || !originalFilename.contains(".")) {
            throw new IllegalArgumentException("File must have a valid extension");
        }
        String ext = originalFilename.substring(originalFilename.lastIndexOf('.')).toLowerCase();
        Set<String> validExtensions = ALLOWED_EXTENSIONS.get(contentType);
        if (validExtensions == null || !validExtensions.contains(ext)) {
            throw new IllegalArgumentException("File extension '" + ext + "' does not match declared type '" + contentType + "'");
        }
    }

    /**
     * Returns true when {@code remoteAddr} resolves to a loopback address (local-only endpoints).
     */
    public static boolean isLoopbackAddress(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(remoteAddr.trim()).isLoopbackAddress();
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Rejects path traversal attempts, matrix parameters, backslashes, and encoded bypass sequences.
     */
    public static boolean hasUnsafePathSequences(String rawUri) {
        if (rawUri == null || rawUri.isEmpty()) {
            return false;
        }
        String lower = rawUri.toLowerCase();
        return rawUri.contains("..")
                || rawUri.contains(";")
                || rawUri.contains("\\")
                || lower.contains("%2e")
                || lower.contains("%2f")
                || lower.contains("%5c")
                || lower.contains("%00")
                || rawUri.indexOf('\0') >= 0
                || rawUri.indexOf('\r') >= 0
                || rawUri.indexOf('\n') >= 0;
    }
}
