package com.productivity.core.security;

import java.nio.file.Path;
import java.util.UUID;

/** Server-assigned workspace bound for the duration of an authenticated request. */
public final class Workspace {
    private static final ThreadLocal<UUID> ACTIVE = new ThreadLocal<>();
    private Workspace() {}

    public static void enter(UUID id) { ACTIVE.set(id); }
    public static void leave() { ACTIVE.remove(); }
    public static UUID current() { return ACTIVE.get(); }
    public static String schema(UUID id) { return "ws_" + id.toString().replace("-", ""); }

    public static Path directory(Path legacyPath) {
        UUID id = current();
        return id == null ? legacyPath : legacyPath.getParent().resolve("workspaces")
                .resolve(id.toString()).resolve(legacyPath.getFileName());
    }
}
