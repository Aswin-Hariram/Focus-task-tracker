package com.productivity.settingsbackup.service;

import com.productivity.core.port.AccountPort;
import com.productivity.core.port.ExportArchivePort;
import com.productivity.core.security.Workspace;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskRepository;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FocusStorage implements ExportArchivePort {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    @org.springframework.beans.factory.annotation.Autowired
    private AccountPort accounts;
    @org.springframework.beans.factory.annotation.Autowired
    private com.productivity.task.repository.TaskTimeLogRepository sessions;
    @org.springframework.beans.factory.annotation.Autowired
    private BackupService backups;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.productivity.task.repository.TaskIterationRepository taskIterations;

    private final Path state;
    private final Path defaultLocation;
    private final Path legacyDefault;
    private final TaskRepository tasks;
    private final ProgressUpdateRepository progress;
    private final TaskActivityRepository activity;
    private final AttachmentService attachments;
    private final ReferenceLinkRepository links;

    @org.springframework.beans.factory.annotation.Autowired
    public FocusStorage(@Value("${app.storage.root:./storage}") String storageRoot,
                        @Value("${app.storage.default-location:${user.home}/Documents}") String defaultLocation,
                        TaskRepository tasks,
                        ProgressUpdateRepository progress, TaskActivityRepository activity,
                        AttachmentService attachments, ReferenceLinkRepository links) {
        this(storageRoot, defaultLocation, tasks, progress, activity, attachments, links, legacyWindowsDefault());
    }

    FocusStorage(String storageRoot, String defaultLocation, TaskRepository tasks,
                 ProgressUpdateRepository progress, TaskActivityRepository activity,
                 AttachmentService attachments, ReferenceLinkRepository links, Path legacyDefault) {
        this.state = Path.of(storageRoot).toAbsolutePath().normalize().resolve("focus-location");
        this.defaultLocation = defaultLocation.isBlank() ? null : Path.of(defaultLocation).toAbsolutePath().normalize();
        this.legacyDefault = legacyDefault;
        this.tasks = tasks;
        this.progress = progress;
        this.activity = activity;
        this.attachments = attachments;
        this.links = links;
    }

    public synchronized Path location() throws IOException {
        if (Files.notExists(locationFile())) return defaultLocation();
        return Path.of(Files.readString(locationFile()));
    }

    public synchronized void select(Path directory) throws IOException {
        if (!directory.isAbsolute()) {
            throw new IllegalArgumentException("Select an existing folder using its full path.");
        }
        if (!Files.isDirectory(directory)) {
            if (isWindowsService()) {
                throw new IOException("The Windows service cannot access this folder. Check that it exists, then configure it with focus.bat install -WorkspaceDocuments.");
            }
            throw new IllegalArgumentException("Select an existing folder using its full path.");
        }

        Path selected = directory.toRealPath();
        Path root = workspaceFolder(selected);
        Path previous = Files.exists(locationFile()) ? location() : legacyDefault;
        if (previous != null && !Files.isDirectory(workspaceFolder(previous), LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(locationFile())) {
            previous = null;
        }
        if (previous != null && Files.exists(previous)) {
            previous = previous.toRealPath();
        }
        boolean sameLocation = previous != null && selected.equals(previous);
        Path rebuildMarker = indexDirectory(selected).resolve("rebuilding");
        if (sameLocation && Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) {
            markRebuild(rebuildMarker);
        }
        boolean reconcileDeletions = sameLocation && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(rebuildMarker);

        if (previous != null && previous.isAbsolute() && !sameLocation) {
            Path oldRoot = workspaceFolder(previous);
            if (Files.isDirectory(oldRoot, LinkOption.NOFOLLOW_LINKS)
                    && (root.startsWith(oldRoot) || oldRoot.startsWith(root))) {
                throw new IllegalArgumentException("Choose a folder outside the current workspace folder.");
            }
        }

        createWorkspaceDirectories(root);
        Path probe = Files.createTempFile(root, ".focus-write-", ".tmp");
        Files.delete(probe);

        if (previous != null && previous.isAbsolute() && !sameLocation) {
            moveWorkspaceContents(previous, selected, root);
        }

        syncAll(selected, reconcileDeletions);
        writeWorkspaceIndex(root);
        Files.deleteIfExists(rebuildMarker);
        Files.createDirectories(state());
        if (Workspace.current() != null) {
            Files.createDirectories(indexDirectory(selected));
            replace(indexDirectory(selected).resolve("initialized"), "1");
        }
        replace(locationFile(), selected.toString());
    }

    public synchronized Path resetToDefault() throws IOException {
        Path fallback = defaultLocation();
        if (fallback == null) {
            throw new IllegalStateException("No default workspace folder is configured.");
        }
        Files.createDirectories(fallback);
        select(fallback);
        return location();
    }

    public Path resolveBaseLocation(Path input) {
        if (!input.isAbsolute()) {
            throw new IllegalArgumentException("Enter a full folder path, including the drive letter on Windows.");
        }
        Path normalized = input.normalize();
        Path suffix = Path.of(workspaceFolderSuffix());
        if (normalized.getNameCount() > suffix.getNameCount() && normalized.endsWith(suffix)) {
            Path base = normalized;
            for (int i = 0; i < suffix.getNameCount(); i++) {
                base = base.getParent();
            }
            return base;
        }
        Path parent = normalized.getParent();
        if (parent != null && normalized.equals(parent.resolve("focus"))) {
            return parent;
        }
        return normalized;
    }

    public String workspaceFolderSuffix() {
        if (Workspace.current() == null) return "focus";
        String name = accounts == null ? "User" : accounts.fullName(Workspace.current());
        return "focus/Users/" + fileComponent(name) + " [" + Workspace.current() + "]";
    }

    private void moveWorkspaceContents(Path oldLocation, Path newLocation, Path newRoot) throws IOException {
        Path oldRoot = workspaceFolder(oldLocation);
        if (Files.isDirectory(oldRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSameFile(oldRoot, newRoot)) {
            boolean inheritDestinationPermissions = oldLocation.equals(legacyDefault);
            try (var walk = Files.walk(oldRoot)) {
                for (Path src : walk.toList()) {
                    if (Files.isSymbolicLink(src) || src.equals(oldRoot)) continue;
                    Path relative = oldRoot.relativize(src);
                    Path target = newRoot.resolve(relative).normalize();
                    if (!target.startsWith(newRoot)) throw new IOException("Invalid Focus storage path.");
                    if (Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)) {
                        ensureDirectory(target);
                    } else if (Files.isRegularFile(src, LinkOption.NOFOLLOW_LINKS)) {
                        ensureDirectory(target.getParent());
                        if (inheritDestinationPermissions) {
                            moveServiceProfileFile(src, target);
                        } else {
                            Files.move(src, target, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            }
            try (var cleanup = Files.walk(oldRoot)) {
                for (Path dir : cleanup.sorted(Comparator.reverseOrder()).toList()) {
                    if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                        try { Files.deleteIfExists(dir); } catch (java.nio.file.DirectoryNotEmptyException ignored) {}
                    }
                }
            }
            if (Files.isDirectory(oldLocation, LinkOption.NOFOLLOW_LINKS)
                    && oldRoot.getParent() != null && oldRoot.getParent().startsWith(oldLocation)) {
                removeEmptyParents(oldLocation, oldRoot.getParent());
            }
        }
        Path oldIndex = indexDirectory(oldLocation);
        Path newIndex = indexDirectory(newLocation);
        if (Files.isDirectory(oldIndex, LinkOption.NOFOLLOW_LINKS) && !oldIndex.equals(newIndex)) {
            Files.createDirectories(newIndex);
            try (var entries = Files.list(oldIndex)) {
                for (Path entry : entries.toList()) {
                    if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        Files.move(entry, newIndex.resolve(entry.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            try { Files.deleteIfExists(oldIndex); } catch (java.nio.file.DirectoryNotEmptyException ignored) {}
        }
    }

    private static void moveServiceProfileFile(Path source, Path target) throws IOException {
        // A file created in Documents inherits its ACL. A same-volume move can retain the service profile ACL.
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            Path copy = Files.createTempFile(target.getParent(), ".focus-move-", ".tmp");
            try {
                try (OutputStream output = Files.newOutputStream(copy)) {
                    Files.copy(source, output);
                }
                Files.move(copy, target);
            } finally {
                Files.deleteIfExists(copy);
            }
        } else if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || Files.mismatch(source, target) != -1) {
            throw new IOException("A different file already exists in the new workspace: " + target);
        }
        Files.delete(source);
    }

    private static Path legacyWindowsDefault() {
        Path home = Path.of(System.getProperty("user.home", ".")).toAbsolutePath().normalize();
        Path parent = home.getParent();
        if (System.getProperty("os.name", "").startsWith("Windows") && parent != null
                && parent.endsWith("ServiceProfiles") && home.endsWith("LocalService")) {
            return home.resolve("Documents");
        }
        return null;
    }

    public static boolean isWindowsService() {
        return System.getenv("FOCUS_DESKTOP_SID") != null || legacyWindowsDefault() != null;
    }

    public synchronized boolean moveLegacyDefault() throws IOException {
        if (legacyDefault == null || defaultLocation() == null || defaultLocation().equals(legacyDefault)
                || Files.notExists(locationFile()) || !legacyDefault.equals(location())) {
            return false;
        }
        resetToDefault();
        return true;
    }

    synchronized void rememberRestoreFolder(Path destination, boolean rebuild) throws IOException {
        Path config = locationFile();
        String previous = Files.exists(config) ? Files.readString(config) : null;
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    public void afterCompletion(int status) {
                        if (status != STATUS_ROLLED_BACK) return;
                        try {
                            if (previous == null) Files.deleteIfExists(config);
                            else replace(config, previous);
                        } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                    }
                });
        Files.createDirectories(config.getParent());
        if (rebuild) {
            ensureDirectory(workspaceFolder(destination));
            syncAll(destination, false);
        }
        replace(config, destination.toString());
    }

    public synchronized void syncAll() throws IOException {
        if (initializeDefault()) return;
        Path selected = location();
        if (selected != null && !rebuildMissingWorkspace(selected)) {
            syncAll(selected, true);
            writeWorkspaceIndex(workspaceFolder(selected));
        }
    }

    private void syncAll(Path selected, boolean reconcileDeletions) throws IOException {
        for (Task task : tasks.findAll()) sync(selected, task.getId(), reconcileDeletions);
        Path index = indexDirectory(selected);
        if (!Files.isDirectory(index)) return;
        try (var entries = Files.list(index)) {
            for (Path entry : entries.filter(path -> path.getFileName().toString().matches("[0-9]+")).toList()) {
                long id = Long.parseLong(entry.getFileName().toString());
                if (!tasks.existsById(id)) sync(selected, id, reconcileDeletions);
            }
        }
    }

    public synchronized void sync(long taskId) throws IOException {
        if (initializeDefault()) return;
        Path selected = location();
        if (selected != null && !rebuildMissingWorkspace(selected)) {
            sync(selected, taskId, true);
            writeWorkspaceIndex(workspaceFolder(selected));
        }
    }

    public synchronized Path attachmentPath(long taskId, String storedName) throws IOException {
        if (storedName == null || storedName.isBlank()) return null;
        if (initializeDefault()) return null;
        Path selected = location();
        if (selected == null) return null;
        Path root = workspaceFolder(selected);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return null;
        Path index = indexDirectory(selected).resolve(Long.toString(taskId));
        if (!Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS)) return null;
        Properties props = new Properties();
        try (InputStream input = Files.newInputStream(index)) {
            props.load(input);
        }
        String relative = props.getProperty("file-" + storedName);
        if (relative == null || relative.isBlank()) return null;
        Path target = managedPath(root, relative);
        return Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) ? target : null;
    }

    public synchronized Path stageRememberAttachment(UUID attachmentId, String fileName, byte[] content) throws IOException {
        if (attachmentId == null || content == null) {
            throw new IllegalArgumentException("Invalid Remember attachment.");
        }
        initializeDefault();
        Path selected = location();
        if (selected == null) {
            throw new IOException("No Focus workspace folder is configured.");
        }
        Path root = workspaceFolder(selected);
        Path rememberDir = managedPath(root, "Remember");
        ensureDirectory(rememberDir);
        String safe = attachmentName(fileName == null || fileName.isBlank() ? "attachment" : fileName);
        Path target = managedPath(root, "Remember/" + safe);
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            byte[] existing = Files.readAllBytes(target);
            if (java.util.Arrays.equals(existing, content)) {
                return target;
            }
            String shortId = attachmentId.toString().substring(0, 8);
            int dot = safe.lastIndexOf('.');
            String disambiguated = (dot <= 0 ? safe : safe.substring(0, dot))
                    + " [" + shortId + "]" + (dot <= 0 ? "" : safe.substring(dot));
            target = managedPath(root, "Remember/" + disambiguated);
        }
        Path temp = Files.createTempFile(rememberDir, ".focus-remember-", ".tmp");
        try {
            Files.write(temp, content);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return target;
    }

    private boolean rebuildMissingWorkspace(Path selected) throws IOException {
        if (!selected.isAbsolute() || !Files.isDirectory(selected)) {
            if (!selected.equals(defaultLocation()) || !Files.notExists(selected)) {
                throw new IOException("The selected Focus folder is unavailable: " + selected);
            }
            Files.createDirectories(selected);
        }

        Path root = workspaceFolder(selected);
        Path rebuildMarker = indexDirectory(selected).resolve("rebuilding");
        if (!Files.notExists(root, LinkOption.NOFOLLOW_LINKS) && !Files.exists(rebuildMarker)) {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The selected Focus folder is unavailable: " + root);
            }
            return false;
        }

        markRebuild(rebuildMarker);
        createWorkspaceDirectories(root);
        // Retry a partial rebuild without interpreting its missing files as user deletions.
        syncAll(selected, false);
        Files.delete(rebuildMarker);
        return true;
    }

    private static void markRebuild(Path marker) throws IOException {
        Files.createDirectories(marker.getParent());
        replace(marker, "1");
    }

    private static void createWorkspaceDirectories(Path root) throws IOException {
        ensureDirectory(root);
        if (Workspace.current() != null) {
            for (String section : List.of("Tasks", "Exports/Tasks", "Exports/Analytics", "Trash")) {
                ensureDirectory(managedPath(root, section));
            }
        }
    }

    private boolean initializeDefault() throws IOException {
        if (defaultLocation() == null) return false;
        if (moveLegacyDefault()) return true;
        if (Files.exists(locationFile())) {
            Path legacy = state().resolve("files");
            Path selected = location();
            if (!selected.isAbsolute()) return false;
            if (Workspace.current() != null && Files.isDirectory(selected) && !(Files.exists(legacy) && Files.isSameFile(selected, legacy))
                    && Files.notExists(indexDirectory(selected).resolve("initialized"))) {
                select(selected);
                return true;
            }
            if (Workspace.current() == null || !Files.isDirectory(legacy)
                    || !Files.exists(location()) || !Files.isSameFile(legacy, location())
                    || defaultLocation().equals(location())) return false;
        }
        Files.createDirectories(defaultLocation());
        select(defaultLocation());
        return true;
    }

    private void sync(Path selected, long id, boolean reconcileDeletions) throws IOException {
        Path root = workspaceFolder(selected);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The selected Focus folder is unavailable.");
        }

        Path index = indexDirectory(selected).resolve(Long.toString(id));
        Properties previous = new Properties();
        if (Files.exists(index)) {
            try (InputStream input = Files.newInputStream(index)) {
                previous.load(input);
            }
        }

        Task task = tasks.findById(id).orElse(null);
        Properties current = new Properties();
        if (task != null) {
            syncTask(root, previous, current, task, reconcileDeletions);
        } else if (Workspace.current() != null && !previous.isEmpty()) {
            var item = backups.deletedTaskSummary(id);
            if (item != null) {
                String prefix = "Trash/" + item.deletedAt().toLocalDate() + " - " + fileComponent(item.name())
                        + " [" + id + "]/";
                for (String key : previous.stringPropertyNames()) {
                    String old = previous.getProperty(key);
                    String dest = old.startsWith("Tasks/") ? prefix + old.substring(6) : old;
                    Path source = managedPath(root, old);
                    Path target = managedPath(root, dest);
                    if (!source.equals(target) && Files.isRegularFile(source)) {
                        ensureDirectory(target.getParent());
                        Files.move(source, target);
                    }
                    if (Files.exists(target)) current.setProperty(key, dest);
                }
            }
        }

        for (String key : previous.stringPropertyNames()) {
            String oldPath = previous.getProperty(key);
            if (current.containsValue(oldPath)) continue;
            Path path = managedPath(root, oldPath);
            String replacement = current.getProperty(key);
            if (replacement != null && Files.exists(path)
                    && Files.isSameFile(path, managedPath(root, replacement))) continue;
            Files.deleteIfExists(path);
            removeEmptyParents(root, path.getParent());
        }

        if (current.isEmpty()) {
            Files.deleteIfExists(index);
        } else if (!current.equals(previous)) {
            Files.createDirectories(index.getParent());
            Path temp = Files.createTempFile(index.getParent(), ".focus-", ".tmp");
            try {
                try (OutputStream output = Files.newOutputStream(temp)) {
                    current.store(output, null);
                }
                Files.move(temp, index, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
    }

    private void syncTask(Path root, Properties previous, Properties current, Task task,
                          boolean reconcileDeletions) throws IOException {
        Long id = task.getId();
        boolean account = Workspace.current() != null;
        String folder = (account ? "Tasks/" : "") + fileComponent(task.getName()) + " [" + id + "]/";
        Map<Long, String> updateFolders = new HashMap<>();
        Map<Long, String> updateMessages = new HashMap<>();
        List<TimelineMessage> messages = new ArrayList<>();
        String description = task.getDescription() == null ? "" : task.getDescription();
        messages.add(new TimelineMessage(task.getCreatedAt(), "Task created", description));
        for (var update : progress.findByTaskIdOrderByRecordedAtDesc(id)) {
            String updateFolder = folder + "Progress update - " + STAMP.format(update.getRecordedAt()) + " [" + update.getId() + "]/";
            if (account) updateFolder = folder + "Progress Updates/" + update.getRecordedAt().toLocalDate() + " - "
                    + fileComponent(update.getDescription()) + " [" + update.getId() + "]/";
            updateFolders.put(update.getId(), updateFolder);
            String message = update.getDescription();
            if (update.getReminder() != null && !update.getReminder().isBlank()) {
                message += "\n\nReminder\n" + update.getReminder();
            }
            updateMessages.put(update.getId(), message);
            messages.add(new TimelineMessage(update.getRecordedAt(), "Progress update", message));
        }

        String created = folder + "Task created - " + STAMP.format(task.getCreatedAt()) + "/";
        if (account) {
            created = folder;
            for (String section : List.of("Attachments", "Progress Updates", "Work Sessions", "Completion"))
                ensureDirectory(managedPath(root, folder + section));
            for (var session : sessions.findByTaskIdOrderByStartedAtDesc(id)) {
                String title = session.getNote() == null || session.getNote().isBlank() ? "Work session" : session.getNote();
                String path = folder + "Work Sessions/" + session.getStartedAt().toLocalDate() + " - "
                        + fileComponent(title) + " [" + session.getId() + "]/session.txt";
                writeText(root, current, "session-" + session.getId(), path, title + "\n" + session.getFormattedDuration());
            }
        }
        final String taskFiles = created;
        var storedIterations = taskIterations == null ? List.<com.productivity.task.entity.TaskIteration>of()
                : taskIterations.findByTaskIdOrderByIterationNumberAsc(id);
        Map<Integer, String> pastIterationFolders = new HashMap<>();
        for (var iter : storedIterations) {
            if (iter.getIterationNumber() < task.getIteration()) {
                String iterFolder = folder + "Iterations/Iteration " + iter.getIterationNumber() + "/";
                pastIterationFolders.put(iter.getIterationNumber(), iterFolder);
                String iterNotes = iter.getTaskNotes() == null ? "" : iter.getTaskNotes();
                String scheduleLine = "";
                if (iter.getPlannedDate() != null || iter.getDeadline() != null) {
                    scheduleLine = "\n\n"
                            + (iter.getPlannedDate() != null ? "Planned: " + iter.getPlannedDate() : "")
                            + (iter.getPlannedDate() != null && iter.getDeadline() != null ? " | " : "")
                            + (iter.getDeadline() != null ? "Due: " + iter.getDeadline() : "");
                }
                writeText(root, current, "iter-" + iter.getIterationNumber() + "-message",
                        iterFolder + "message.txt", task.getName() + " (Iteration " + iter.getIterationNumber() + ")"
                                + scheduleLine + "\n\n" + iterNotes);
                if (iter.getCompletedAt() != null) {
                    String iterComp = iter.getCompletionNote() == null ? "" : iter.getCompletionNote();
                    writeText(root, current, "iter-" + iter.getIterationNumber() + "-completion",
                            iterFolder + "completion.txt", iterComp);
                }
            }
        }
        var events = activity.findByTaskIdOrderByOccurredAtDescIdDesc(id);
        events.stream()
                .filter(event -> event.getAction() != TaskActivity.Action.CREATED && event.getProgressUpdateId() == null)
                .map(event -> new TimelineMessage(event.getOccurredAt(), event.getSummary(), event.getNote()))
                .forEach(messages::add);
        writeText(root, current, "created", created + "message.txt", task.getName() + "\n\n" + description);
        if (account) {
            StringBuilder details = new StringBuilder();
            details.append("Task: ").append(task.getName()).append('\n');
            details.append("ID: ").append(id).append('\n');
            if (task.getStatus() != null) details.append("Status: ").append(task.getStatus().name()).append('\n');
            if (task.getPriority() != null) details.append("Priority: ").append(task.getPriority().name()).append('\n');
            details.append("Iteration: ").append(task.getIteration()).append('\n');
            if (task.getPlannedDate() != null) details.append("Planned Date: ").append(task.getPlannedDate()).append('\n');
            if (task.getDeadline() != null) details.append("Deadline: ").append(task.getDeadline()).append('\n');
            if (task.getCreatedAt() != null) details.append("Created: ").append(STAMP.format(task.getCreatedAt())).append('\n');
            if (task.getCompletedAt() != null) details.append("Completed: ").append(STAMP.format(task.getCompletedAt())).append('\n');
            details.append("\nDescription\n-----------\n").append(description.isBlank() ? "(none)" : description).append('\n');
            if (task.getCompletionNote() != null && !task.getCompletionNote().isBlank()) {
                details.append("\nCompletion Note\n---------------\n").append(task.getCompletionNote()).append('\n');
            }
            var allTaskLinks = links.findByTaskIdOrderByCreatedAtDesc(id);
            if (!allTaskLinks.isEmpty()) {
                details.append("\nReference Links\n---------------\n");
                for (var ref : allTaskLinks) {
                    details.append("- ").append(ref.getLabel()).append(": ").append(ref.getUrl()).append('\n');
                }
            }
            writeText(root, current, "details", folder + "Task Details.txt", details.toString());
        }
        if (task.getCompletedAt() != null) {
            String completion = task.getCompletionNote() == null ? "" : task.getCompletionNote();
            writeText(root, current, "completed",
                    (account ? folder + "Completion/message.txt" : folder + "Task completed - " + STAMP.format(task.getCompletedAt()) + "/message.txt"), completion);
            if (events.stream().noneMatch(event -> event.getAction() == TaskActivity.Action.COMPLETED
                    && event.getProgressUpdateId() == null && event.getOccurredAt().equals(task.getCompletedAt()))) {
                messages.add(new TimelineMessage(task.getCompletedAt(), "Task completed", completion));
            }
        }
        String timeline = messages.stream().sorted(Comparator.comparing(TimelineMessage::time))
                .map(message -> STAMP.format(message.time()) + "  " + message.title()
                        + (message.text() == null || message.text().isBlank() ? "" : "\n" + message.text()))
                .collect(Collectors.joining("\n\n"));
        writeText(root, current, "timeline", folder + "timeline.txt", timeline);

        for (var update : progress.findByTaskIdOrderByRecordedAtDesc(id)) {
            String updateFolder = updateFolders.get(update.getId());
            String message = updateMessages.get(update.getId());
            String fullMessage = message
                    + "\n\n==================================================\n"
                    + "Messages (from task creation to the task end):\n"
                    + "==================================================\n\n"
                    + timeline;
            writeText(root, current, "message-" + update.getId(), updateFolder + "message.txt", fullMessage);
            writeText(root, current, "timeline-" + update.getId(), updateFolder + "timeline.txt", timeline);
        }

        for (var attachment : attachments.allFilesForTask(id)) {
            String key = "file-" + attachment.getStoredName();
            String oldPath = previous.getProperty(key);
            Path oldFile = oldPath == null ? null : managedPath(root, oldPath);
            if (reconcileDeletions && oldFile != null && Files.isDirectory(oldFile.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(oldFile, LinkOption.NOFOLLOW_LINKS)) {
                attachments.deleteFile(id, attachment.getId());
                continue;
            }
            String targetFolder = updateFolders.getOrDefault(attachment.getProgressUpdateId(), created);
            Integer iterNum = attachment.getIterationNumber();
            boolean pastTaskAttachment = attachment.getProgressUpdateId() == null
                    && iterNum != null && iterNum < task.getIteration()
                    && pastIterationFolders.containsKey(iterNum);
            String relativePath = (pastTaskAttachment ? pastIterationFolders.get(iterNum) : targetFolder)
                    + "attachments/" + attachment.getId() + " - " + attachmentName(attachment.getOriginalName());
            if (account) {
                String parent = attachment.getProgressUpdateId() == null
                        ? (pastTaskAttachment ? pastIterationFolders.get(iterNum) + "Attachments/" : folder + "Attachments/")
                        : targetFolder;
                String name = attachmentName(attachment.getOriginalName());
                relativePath = parent + name;
                int n = 2;
                while (current.containsValue(relativePath) || (Files.exists(managedPath(root, relativePath))
                        && !relativePath.equals(oldPath))) {
                    int dot = name.lastIndexOf('.');
                    relativePath = parent + (dot <= 0 ? name : name.substring(0, dot)) + " (" + n++ + ")"
                            + (dot <= 0 ? "" : name.substring(dot));
                }
            }
            Path target = managedPath(root, relativePath);
            ensureDirectory(target.getParent());
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                try (InputStream input = attachments.load(attachment).getInputStream()) {
                    Path temp = Files.createTempFile(target.getParent(), ".focus-", ".tmp");
                    try {
                        Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING);
                        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                    } finally {
                        Files.deleteIfExists(temp);
                    }
                } catch (com.productivity.core.exception.ResourceNotFoundException ex) {
                    continue;
                }
            }
            current.setProperty(key, relativePath);
        }

        Map<String, List<ReferenceLink>> linksByFolder = links.findByTaskIdOrderByCreatedAtDesc(id).stream()
                .collect(Collectors.groupingBy(link -> {
                    if (link.getProgressUpdateId() != null) {
                        return updateFolders.getOrDefault(link.getProgressUpdateId(), taskFiles);
                    }
                    Integer iterNum = link.getIterationNumber();
                    if (iterNum != null && iterNum < task.getIteration() && pastIterationFolders.containsKey(iterNum)) {
                        return pastIterationFolders.get(iterNum);
                    }
                    return taskFiles;
                }));
        for (var group : linksByFolder.entrySet()) {
            List<ReferenceLink> references = group.getValue();
            Long updateId = references.get(0).getProgressUpdateId();
            Integer iterNum = references.get(0).getIterationNumber();
            String key = updateId != null
                    ? "links-" + updateId
                    : (iterNum != null && iterNum < task.getIteration() ? "links-iter-" + iterNum : "links-created");
            String oldPath = previous.getProperty(key);
            Path oldLinkFile = oldPath == null ? null : managedPath(root, oldPath);
            if (reconcileDeletions && oldLinkFile != null && Files.isDirectory(oldLinkFile.getParent(), LinkOption.NOFOLLOW_LINKS)
                    && Files.notExists(oldLinkFile, LinkOption.NOFOLLOW_LINKS)) {
                links.deleteAll(references);
                continue;
            }
            String content = references.stream().map(link -> link.getLabel() + "\n" + link.getUrl())
                    .collect(Collectors.joining("\n\n"));
            writeText(root, current, key, group.getKey() + "links.txt", content);
        }
    }

    public Path windowsBackupFolder() throws IOException {
        if (!System.getProperty("os.name", "").startsWith("Windows") || defaultLocation == null
                || defaultLocation.equals(legacyDefault) || Workspace.current() == null) return null;
        return backupFolder();
    }

    Path backupFolder() throws IOException {
        Path workspace = workspaceFolder(defaultLocation);
        return managedPath(defaultLocation.resolve("focus"), "Backups/" + workspace.getFileName());
    }

    @FunctionalInterface
    public interface BackupWriter {
        void write(OutputStream output) throws IOException;
    }

    public Path saveBackup(BackupWriter writer) throws IOException {
        Path folder = backupFolder();
        ensureDirectory(folder);
        Path temp = Files.createTempFile(folder, ".focus-backup-", ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(temp)) {
                writer.write(out);
            }
            String name = "focus-backup-" + LocalDateTime.now().format(STAMP) + "-" + UUID.randomUUID() + ".zip";
            return Files.move(temp, folder.resolve(name));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public synchronized void saveExport(String filename, byte[] content) throws IOException {
        initializeDefault();
        Path selected = location();
        if (selected == null) return;
        Path root = workspaceFolder(selected);
        String section = filename.startsWith("productivity-report") ? "Analytics" : "Tasks";
        Path dir = managedPath(root, "Exports/" + section);
        ensureDirectory(dir);
        String base = java.time.LocalDate.now() + " - " + attachmentName(filename);
        for (int n = 1; ; n++) {
            int dot = base.lastIndexOf('.');
            String name = n == 1 ? base : (dot <= 0 ? base + " (" + n + ")"
                    : base.substring(0, dot) + " (" + n + ")" + base.substring(dot));
            try {
                Files.write(dir.resolve(name), content, java.nio.file.StandardOpenOption.CREATE_NEW);
                writeWorkspaceIndex(root);
                return;
            } catch (java.nio.file.FileAlreadyExistsException occupied) {
                // Keep earlier exports.
            }
        }
    }

    private void writeWorkspaceIndex(Path root) {
        if (root == null || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            String readme = buildWorkspaceReadme();
            Path readmePath = managedPath(root, "README.txt");
            if (!Files.isRegularFile(readmePath, LinkOption.NOFOLLOW_LINKS) || !Files.readString(readmePath).equals(readme)) {
                replace(readmePath, readme);
            }
            String html = buildWorkspaceIndexHtml(root);
            Path htmlPath = managedPath(root, "index.html");
            if (!Files.isRegularFile(htmlPath, LinkOption.NOFOLLOW_LINKS) || !Files.readString(htmlPath).equals(html)) {
                replace(htmlPath, html);
            }
        } catch (IOException | RuntimeException ex) {
            // Keep sync resilient even if optional index files cannot be updated.
        }
    }

    private String buildWorkspaceReadme() {
        boolean account = Workspace.current() != null;
        if (!account) {
            return """
                    Focus Workspace Folder
                    ======================
                    Open index.html in any browser for a quick searchable directory of your tasks and files.

                    Each task folder contains:
                      - message.txt          Task title and description
                      - timeline.txt         Chronological activity history
                      - attachments/         Task file attachments
                      - links.txt            Saved reference links
                      - Progress update .../ Timestamped progress updates, notes, and files
                    """;
        }
        return """
                Focus Workspace Folder
                ======================
                Open index.html in any browser for a quick searchable directory of your tasks, attachments, exports, and trash.

                Folder Structure
                ----------------
                Tasks/
                  <Task Name> [<id>]/
                    Task Details.txt     Summary (status, priority, dates, description, links)
                    message.txt          Task title and description
                    timeline.txt         Chronological activity history
                    links.txt            Saved reference links
                    Attachments/         Files attached directly to the task
                    Progress Updates/    Timestamped progress notes and update attachments
                    Work Sessions/       Logged work session notes and durations
                    Completion/          Completion note (when completed)
                    Iterations/          Previous task iterations (for recurring/reopened tasks)

                Exports/
                  Tasks/                 Exported CSV and Excel task sheets
                  Analytics/             Exported analytics reports

                Remember/                Remember attachments revealed from the Focus app

                Trash/                   Deleted tasks and their archived files
                """;
    }

    private String buildWorkspaceIndexHtml(Path root) throws IOException {
        boolean account = Workspace.current() != null;
        List<Task> allTasks = new ArrayList<>(tasks.findAll());
        allTasks.sort(Comparator.comparing(Task::getName, String.CASE_INSENSITIVE_ORDER));

        StringBuilder taskRows = new StringBuilder();
        for (Task task : allTasks) {
            String folder = (account ? "Tasks/" : "") + fileComponent(task.getName()) + " [" + task.getId() + "]/";
            Path taskDir = root.resolve(folder).normalize();
            String status = task.getStatus() != null ? task.getStatus().name().replace('_', ' ') : "ACTIVE";
            String priority = task.getPriority() != null ? task.getPriority().name() : "";
            String due = task.getDeadline() != null ? task.getDeadline().toString() : "";
            String searchText = (task.getName() + " " + status + " " + priority + " " + due + " " + task.getId()).toLowerCase(java.util.Locale.ROOT);

            StringBuilder filesHtml = new StringBuilder();
            if (Files.isDirectory(taskDir, LinkOption.NOFOLLOW_LINKS)) {
                try (var walk = Files.walk(taskDir, 3)) {
                    List<Path> files = walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                            .sorted(Comparator.comparing(p -> taskDir.relativize(p).toString().toLowerCase(java.util.Locale.ROOT)))
                            .toList();
                    for (Path file : files) {
                        String rel = root.relativize(file).toString().replace('\\', '/');
                        String label = taskDir.relativize(file).toString().replace('\\', '/');
                        filesHtml.append("<a class=\"chip\" href=\"").append(escapeHtml(encodePath(rel))).append("\">")
                                .append(escapeHtml(label)).append("</a>");
                    }
                }
            }

            taskRows.append("<article class=\"card\" data-search=\"").append(escapeHtml(searchText)).append("\">")
                    .append("<div class=\"card-head\">")
                    .append("<a class=\"card-title\" href=\"").append(escapeHtml(encodePath(folder))).append("\">")
                    .append(escapeHtml(task.getName())).append(" <span class=\"muted\">#").append(task.getId()).append("</span></a>")
                    .append("<div class=\"badges\">")
                    .append("<span class=\"badge\">").append(escapeHtml(status)).append("</span>");
            if (!priority.isEmpty()) {
                taskRows.append("<span class=\"badge subtle\">").append(escapeHtml(priority)).append("</span>");
            }
            if (!due.isEmpty()) {
                taskRows.append("<span class=\"badge subtle\">Due ").append(escapeHtml(due)).append("</span>");
            }
            taskRows.append("</div></div>");
            if (filesHtml.length() > 0) {
                taskRows.append("<div class=\"chips\">").append(filesHtml).append("</div>");
            }
            taskRows.append("</article>\n");
        }

        StringBuilder exportsHtml = new StringBuilder();
        Path exportsDir = root.resolve("Exports");
        if (Files.isDirectory(exportsDir, LinkOption.NOFOLLOW_LINKS)) {
            try (var walk = Files.walk(exportsDir, 3)) {
                for (Path file : walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                        .sorted(Comparator.reverseOrder()).toList()) {
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    String label = exportsDir.relativize(file).toString().replace('\\', '/');
                    exportsHtml.append("<a class=\"chip\" href=\"").append(escapeHtml(encodePath(rel))).append("\">")
                            .append(escapeHtml(label)).append("</a>");
                }
            }
        }

        StringBuilder quickLinks = new StringBuilder();
        if (account) {
            for (String section : List.of("Tasks", "Exports", "Remember", "Trash")) {
                if (Files.isDirectory(root.resolve(section), LinkOption.NOFOLLOW_LINKS)) {
                    quickLinks.append("<a class=\"pill\" href=\"").append(escapeHtml(encodePath(section + "/")))
                            .append("\">").append(escapeHtml(section)).append("</a>");
                }
            }
        }

        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Focus Workspace</title>
                <style>
                :root { color-scheme: light dark; --bg: #f8fafc; --card: #ffffff; --text: #0f172a; --muted: #64748b; --border: #e2e8f0; --accent: #2563eb; --chip: #f1f5f9; }
                @media (prefers-color-scheme: dark) { :root { --bg: #09090b; --card: #141416; --text: #f4f4f5; --muted: #a1a1aa; --border: #27272a; --accent: #60a5fa; --chip: #1f1f23; } }
                * { box-sizing: border-box; }
                body { margin: 0; padding: 24px; font-family: system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; background: var(--bg); color: var(--text); }
                .wrap { max-width: 980px; margin: 0 auto; }
                header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 18px; }
                h1 { margin: 0; font-size: 1.4rem; }
                .sub { margin: 4px 0 0; color: var(--muted); font-size: .9rem; }
                .search { padding: 9px 12px; border: 1px solid var(--border); border-radius: 10px; background: var(--card); color: var(--text); min-width: 240px; font-size: .92rem; }
                .pills { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 18px; }
                .pill { text-decoration: none; color: var(--accent); background: var(--card); border: 1px solid var(--border); padding: 6px 12px; border-radius: 999px; font-size: .86rem; font-weight: 600; }
                .pill:hover { border-color: var(--accent); }
                h2 { font-size: 1rem; margin: 22px 0 10px; color: var(--muted); text-transform: uppercase; letter-spacing: .04em; }
                .card { background: var(--card); border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; margin-bottom: 10px; }
                .card-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
                .card-title { color: var(--text); text-decoration: none; font-weight: 700; font-size: .98rem; }
                .card-title:hover { color: var(--accent); }
                .muted { color: var(--muted); font-weight: 500; }
                .badges { display: flex; flex-wrap: wrap; gap: 6px; }
                .badge { background: var(--chip); border: 1px solid var(--border); padding: 2px 8px; border-radius: 999px; font-size: .74rem; font-weight: 600; }
                .badge.subtle { color: var(--muted); }
                .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
                .chip { text-decoration: none; color: var(--accent); background: var(--chip); border: 1px solid var(--border); padding: 3px 8px; border-radius: 7px; font-size: .78rem; }
                .chip:hover { border-color: var(--accent); }
                .empty { color: var(--muted); font-size: .9rem; }
                </style>
                </head>
                <body>
                <div class="wrap">
                  <header>
                    <div>
                      <h1>Focus Workspace</h1>
                      <p class="sub">%d task(s) synced · Updated %s</p>
                    </div>
                    <input class="search" id="q" type="search" placeholder="Filter tasks, status, priority..." aria-label="Filter tasks">
                  </header>
                  %s
                  <h2>Tasks</h2>
                  <div id="tasks">%s</div>
                  %s
                </div>
                <script>
                document.getElementById('q').addEventListener('input', e => {
                  const term = e.target.value.trim().toLowerCase();
                  document.querySelectorAll('#tasks .card').forEach(card => {
                    card.hidden = term && !card.dataset.search.includes(term);
                  });
                });
                </script>
                </body>
                </html>
                """.formatted(
                allTasks.size(),
                escapeHtml(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))),
                quickLinks.length() > 0 ? "<nav class=\"pills\">" + quickLinks + "</nav>" : "",
                taskRows.length() > 0 ? taskRows.toString() : "<p class=\"empty\">No tasks synced yet.</p>",
                exportsHtml.length() > 0 ? "<h2>Exports</h2><div class=\"card\"><div class=\"chips\" style=\"margin-top:0\">" + exportsHtml + "</div></div>" : "");
    }

    private static String encodePath(String path) {
        return java.util.Arrays.stream(path.split("/", -1))
                .map(segment -> java.net.URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(Collectors.joining("/"));
    }

    private static String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private record TimelineMessage(LocalDateTime time, String title, String text) {}

    Path indexDirectory(Path selected) {
        var key = UUID.nameUUIDFromBytes(selected.toString().getBytes(StandardCharsets.UTF_8));
        return Workspace.current() == null ? state().resolve(key.toString()) : state().resolve("users-layout").resolve(key.toString());
    }

    private static void writeText(Path root, Properties current, String key, String relative, String text) throws IOException {
        Path file = managedPath(root, relative);
        ensureDirectory(file.getParent());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !Files.readString(file).equals(text)) {
            replace(file, text);
        }
        current.setProperty(key, relative);
    }

    private static void replace(Path target, String text) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), ".focus-", ".tmp");
        try {
            Files.writeString(temp, text);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String attachmentName(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || name.length() - dot > 12) return fileComponent(name);
        return fileComponent(name.substring(0, dot)) + "." + fileComponent(name.substring(dot + 1));
    }

    private static String fileComponent(String name) {
        if (name == null || name.isBlank()) return "Untitled";
        String clean = name.lines().findFirst().orElse("").replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "_").strip().replaceAll("[. ]+$", "");
        if (clean.isEmpty()) return "Untitled";
        int length = clean.codePointCount(0, clean.length());
        return clean.substring(0, clean.offsetByCodePoints(0, Math.min(55, length)));
    }

    private static Path managedPath(Path root, String relative) throws IOException {
        Path path = root.resolve(relative).normalize();
        if (!path.startsWith(root) || path.equals(root)) throw new IOException("Invalid Focus storage path.");
        for (Path part = path; part != null && !part.equals(root); part = part.getParent()) {
            if (Files.isSymbolicLink(part)) throw new IOException("Focus storage paths cannot contain symbolic links.");
        }
        return path;
    }

    private static void ensureDirectory(Path path) throws IOException {
        Files.createDirectories(path);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Could not open the Focus folder.");
    }

    private static void removeEmptyParents(Path root, Path directory) throws IOException {
        for (Path path = directory; !path.equals(root); path = path.getParent()) {
            try {
                Files.deleteIfExists(path);
            } catch (java.nio.file.DirectoryNotEmptyException ex) {
                return;
            }
        }
    }
    private Path state() { return Workspace.directory(state); }
    private Path locationFile() { return state().resolve("location.txt"); }
    private Path defaultLocation() { return defaultLocation; }

    public Path workspaceFolder(Path selected) throws IOException {
        Path root = selected.resolve("focus");
        if (Workspace.current() == null) return root;
        if (Files.isSymbolicLink(root)) throw new IOException("Choose a folder without symbolic links.");
        String name = accounts == null ? "User" : accounts.fullName(Workspace.current());
        return managedPath(root, "Users/" + fileComponent(name) + " [" + Workspace.current() + "]");
    }
}
