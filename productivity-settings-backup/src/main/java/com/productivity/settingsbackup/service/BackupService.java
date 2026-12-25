package com.productivity.settingsbackup.service;

import com.productivity.core.port.AccountPort;
import com.productivity.core.security.Workspace;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.category.entity.Category;
import com.productivity.category.entity.CategoryIcon;
import com.productivity.category.repository.CategoryRepository;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.framework.security.SecurityPolicyRegistry;
import com.productivity.framework.security.SecurityUtils;
import com.productivity.progress.entity.ProgressUpdate;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.entity.Task;
import com.productivity.task.entity.TaskActivity;
import com.productivity.task.entity.TaskIteration;
import com.productivity.task.entity.TaskTimeLog;
import com.productivity.task.entity.TimerDailySeconds;
import com.productivity.task.entity.TimerInterval;
import com.productivity.task.enums.Priority;
import com.productivity.task.enums.TaskStatus;
import com.productivity.task.enums.TaskTimerStatus;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import com.productivity.task.repository.TaskIterationRepository;
import com.productivity.task.service.TaskService;
import com.productivity.task.service.TrashFileCleanup;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.CheckedInputStream;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
public class BackupService {
    private static final Logger LOG = LoggerFactory.getLogger(BackupService.class);
    private static final String MANIFEST = "focus-backup.json";
    private static final int MAX_BACKUP_ENTRIES = 10_000;

    @Autowired @org.springframework.context.annotation.Lazy
    private AccountArchive accountArchive;
    @Autowired @org.springframework.context.annotation.Lazy
    private FocusStorage focusStorage;
    @Autowired @org.springframework.context.annotation.Lazy
    private AccountPort accounts;
    @Autowired(required = false)
    private WorkspacePreferencesService preferences;

    private final CategoryRepository categories;
    private final TaskRepository tasks;
    private final TaskActivityRepository activity;
    private final ProgressUpdateRepository updates;
    private final AttachmentRepository attachments;
    private final ReferenceLinkRepository links;
    private final TaskTimeLogRepository timeLogs;
    private final ObjectMapper objectMapper;
    private final Path attachmentRoot;
    private final Path progressRoot;
    private final JdbcTemplate jdbc;
    private final TaskIterationRepository iterations;
    private final TaskService taskService;
    private final TrashFileCleanup trashFiles;

    public BackupService(CategoryRepository categories, TaskRepository tasks, TaskActivityRepository activity,
                         ProgressUpdateRepository updates, AttachmentRepository attachments,
                         ReferenceLinkRepository links, TaskTimeLogRepository timeLogs,
                         TaskIterationRepository iterations, ObjectMapper objectMapper, JdbcTemplate jdbc,
                         @Value("${app.storage.root:./storage}") String storageRoot) {
        this(categories, tasks, activity, updates, attachments, links, timeLogs, iterations,
                null, null, objectMapper, jdbc, storageRoot);
    }

    @Autowired
    public BackupService(CategoryRepository categories, TaskRepository tasks, TaskActivityRepository activity,
                         ProgressUpdateRepository updates, AttachmentRepository attachments,
                         ReferenceLinkRepository links, TaskTimeLogRepository timeLogs,
                         TaskIterationRepository iterations, TaskService taskService, TrashFileCleanup trashFiles,
                         ObjectMapper objectMapper, JdbcTemplate jdbc,
                         @Value("${app.storage.root:./storage}") String storageRoot) {
        this.categories = categories;
        this.tasks = tasks;
        this.activity = activity;
        this.updates = updates;
        this.attachments = attachments;
        this.links = links;
        this.timeLogs = timeLogs;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        this.iterations = iterations;
        this.taskService = taskService;
        this.trashFiles = trashFiles;
        Path base = Path.of(storageRoot).toAbsolutePath().normalize();
        this.attachmentRoot = base.resolve("task-attachments");
        this.progressRoot = base.resolve("progress-attachments");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void createBackup(OutputStream output) throws IOException {
        if (Workspace.current() != null && accountArchive != null && accountArchive.supported()) {
            accountArchive.write(output);
            return;
        }
        List<Attachment> allAttachments = attachments.findAll();
        List<StagedFileEntry> extraEntries = new ArrayList<>();
        List<DeletedTaskArchiveData> deletedArchive = jdbc == null ? List.of() : collectDeletedTasksForBackup(extraEntries);
        List<TrashOperation> trashOps = jdbc == null ? List.of() : collectTrashOperationsForBackup();
        WorkspaceSettingsData settingsData = jdbc == null ? null : readWorkspaceSettingsForBackup();
        List<ExportFileData> exportFiles = collectExportsForBackup(extraEntries);

        int totalEntries = 1 + allAttachments.size() + extraEntries.size();
        if (totalEntries > MAX_BACKUP_ENTRIES) {
            throw new BackupEntryLimitException();
        }
        BackupData data = new BackupData(
                3,
                Instant.now(),
                categories.findAll().stream().map(this::categoryData).toList(),
                tasks.findAll().stream().map(this::taskData).toList(),
                updates.findAll().stream().map(this::progressData).toList(),
                allAttachments.stream().map(this::attachmentData).toList(),
                links.findAll().stream().map(this::linkData).toList(),
                activity.findAllByOrderByIdAsc().stream().map(ActivityData::from).toList(),
                iterations.findAll().stream().map(IterationData::from).toList(),
                timeLogs.findAll().stream().map(TimeLogData::from).toList(),
                deletedArchive,
                trashOps,
                settingsData,
                exportFiles
        );

        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry(MANIFEST));
            objectMapper.writer().without(JsonGenerator.Feature.AUTO_CLOSE_TARGET).writeValue(zip, data);
            zip.closeEntry();
            for (Attachment attachment : allAttachments) {
                Path file = safeAttachmentPath(attachment.getStoredName());
                if (!Files.isRegularFile(file)) throw new IOException("Missing attachment file: " + attachment.getOriginalName());
                zip.putNextEntry(new ZipEntry(entryName(attachment.getId())));
                Files.copy(file, zip);
                zip.closeEntry();
            }
            for (StagedFileEntry extra : extraEntries) {
                if (!Files.isRegularFile(extra.path(), LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Missing backup file: " + extra.entryName());
                }
                zip.putNextEntry(new ZipEntry(extra.entryName()));
                Files.copy(extra.path(), zip);
                zip.closeEntry();
            }
        }
    }

    private static Path validateRestoreFolder(Path destination) throws IOException {
        if (!destination.isAbsolute() || !Files.isDirectory(destination)) {
            throw new IllegalArgumentException("Enter the full path to an existing folder that Focus can access.");
        }
        Path base = destination.toRealPath();
        Path focus = base.resolve("focus");
        boolean existingFocus = !Files.notExists(focus, LinkOption.NOFOLLOW_LINKS);
        if (existingFocus && !Files.isDirectory(focus, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("The focus subfolder must be a directory without symbolic links.");
        }
        Path writableFolder = existingFocus ? focus : base;
        try {
            Files.delete(Files.createTempFile(writableFolder, ".focus-restore-check-", ".tmp"));
        } catch (java.nio.file.AccessDeniedException ex) {
            throw new IOException("Focus cannot write to " + writableFolder + ". Check the workspace folder permissions.", ex);
        }
        return base;
    }

    @Transactional(rollbackFor = Exception.class)
    public RestoreResult restore(MultipartFile backup) throws IOException {
        return restore(backup, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public RestoreResult restore(MultipartFile backup, Path destination) throws IOException {
        if (destination != null) destination = validateRestoreFolder(destination);
        if (backup == null || backup.isEmpty()) throw new IllegalArgumentException("Choose a Focus backup archive");
        Path archive = Files.createTempFile("focus-restore-", ".zip");
        try {
            try (var in = backup.getInputStream()) {
                Files.copy(in, archive, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try (ZipFile zip = new ZipFile(archive.toFile())) {
                if (zip.getEntry(AccountArchive.MANIFEST) != null) {
                    if (Workspace.current() == null || accountArchive == null || !accountArchive.supported())
                        throw new IllegalArgumentException("Restore this backup in a PostgreSQL account workspace.");
                    lockWorkspace();
                    RestoreResult result = accountArchive.restore(zip, destination);
                    if (destination != null) focusStorage.rememberRestoreFolder(destination, false);
                    return result;
                }
                Map<String, ZipEntry> entries = readEntries(zip);
                ZipEntry manifest = entries.get(MANIFEST);
                if (manifest == null) throw new IllegalArgumentException("This is not a valid Focus backup archive");
                BackupData data;
                try (var input = zip.getInputStream(manifest)) {
                    data = objectMapper.readValue(input, BackupData.class);
                }
                if (data.version() < 1 || data.version() > 3) throw new IllegalArgumentException("Unsupported backup version: " + data.version());
                validateReferences(data, entries);
                RestoreResult result = restoreData(data, zip, entries, destination);
                if (destination != null && focusStorage != null) focusStorage.rememberRestoreFolder(destination, true);
                return result;
            }
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    public record BackupUser(String email, String fullName) {}

    public List<BackupUser> inspectBackupUsers(MultipartFile backup) throws IOException {
        Path archive = Files.createTempFile("focus-account-preview-", ".zip");
        try {
            try (var input = backup.getInputStream()) {
                Files.copy(input, archive, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try (ZipFile zip = new ZipFile(archive.toFile())) {
                if (zip.getEntry(AccountArchive.MANIFEST) == null) {
                    if (zip.getEntry(MANIFEST) == null) throw new IOException("Invalid Focus backup.");
                    return List.of();
                }
                if (accountArchive == null || !accountArchive.supported()) {
                    throw new IllegalArgumentException("This backup requires a PostgreSQL workspace.");
                }
                var account = accountArchive.readVerifiedManifest(zip).path("account");
                if (!hasBackupUser(account)) return List.of();
                return List.of(new BackupUser(account.path("email").asText(), account.path("fullName").asText()));
            }
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private static boolean hasBackupUser(com.fasterxml.jackson.databind.JsonNode account) {
        return account.isObject() && account.hasNonNull("email") && account.hasNonNull("salt")
                && account.hasNonNull("passwordHash");
    }

    public ProvisionedAccount prepareAccountForRestore(MultipartFile backup, String email, String password,
                                                       String fullName, Path destination) throws IOException {
        return prepareAccountForRestore(backup, email, password, fullName, destination, false);
    }

    public ProvisionedAccount prepareAccountForRestore(MultipartFile backup, String email, String password,
                                                       String fullName, Path destination,
                                                       boolean replaceExisting) throws IOException {
        if (accounts == null) {
            throw new IllegalStateException("Account management is unavailable.");
        }
        if (destination != null) destination = validateRestoreFolder(destination);
        if (backup == null || backup.isEmpty()) {
            throw new IllegalArgumentException("Choose a Focus backup archive.");
        }
        String normalizedEmail = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        if (normalizedEmail.length() > 254 || !normalizedEmail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new IllegalArgumentException("Enter a valid email address.");
        }
        UUID existingId = accounts.findIdByEmail(normalizedEmail);
        if (existingId != null) {
            if (!replaceExisting) {
                throw new IllegalArgumentException("This email is already registered. Sign in and restore from Settings.");
            }
            authenticateExistingAccount(normalizedEmail, password, existingId);
        }

        Path archive = Files.createTempFile("focus-account-check-", ".zip");
        try {
            try (var in = backup.getInputStream()) {
                Files.copy(in, archive, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try (ZipFile zip = new ZipFile(archive.toFile())) {
                if (zip.getEntry(AccountArchive.MANIFEST) != null) {
                    if (accountArchive == null || !accountArchive.supported()) {
                        throw new IllegalArgumentException("This backup requires a PostgreSQL workspace.");
                    }
                    var manifest = accountArchive.readVerifiedManifest(zip);
                    var accountNode = manifest.path("account");
                    if (existingId != null) {
                        if (hasBackupUser(accountNode)) {
                            String backupEmail = accountNode.path("email").asText("").strip().toLowerCase(Locale.ROOT);
                            if (!normalizedEmail.equals(backupEmail)) {
                                throw new IllegalArgumentException("The selected user does not match the account in this backup.");
                            }
                        }
                        accounts.ensurePrepared(existingId);
                        return new ProvisionedAccount(existingId, existingDisplayName(existingId, fullName), false);
                    }
                    if (hasBackupUser(accountNode)) {
                        String backupEmail = accountNode.path("email").asText("").strip().toLowerCase(Locale.ROOT);
                        if (!normalizedEmail.equals(backupEmail)) {
                            throw new IllegalArgumentException("The selected user does not match the account in this backup.");
                        }
                        if (password != null && !password.isEmpty() && !accounts.verifyPassword(
                                password, accountNode.path("salt").asText(), accountNode.path("passwordHash").asText())) {
                            throw new IllegalArgumentException("The email or password does not match the account in this backup.");
                        }
                        if (!accounts.verifyPassword(password, accountNode.path("salt").asText(), accountNode.path("passwordHash").asText())) {
                            throw new IllegalArgumentException("Enter the original account password.");
                        }
                        UUID preferredId = parseUuidOrNull(accountNode.path("id").asText(null));
                        String name = accountNode.path("fullName").asText("").strip();
                        if (name.isEmpty()) name = normalizeFullNameOrDefault(fullName);
                        UUID createdId = accounts.restoreAccount(preferredId, name, normalizedEmail,
                                accountNode.path("salt").asText(), accountNode.path("passwordHash").asText());
                        try {
                            accounts.prepare(createdId);
                            return new ProvisionedAccount(createdId, name, true);
                        } catch (RuntimeException ex) {
                            accounts.delete(createdId);
                            throw ex;
                        }
                    }
                    String validatedName = validateNewAccountInputs(fullName, password);
                    UUID createdId = accounts.create(validatedName, normalizedEmail, password);
                    try {
                        accounts.prepare(createdId);
                        return new ProvisionedAccount(createdId, validatedName, true);
                    } catch (RuntimeException ex) {
                        accounts.delete(createdId);
                        throw ex;
                    }
                }

                Map<String, ZipEntry> entries = readEntries(zip);
                ZipEntry manifest = entries.get(MANIFEST);
                if (manifest == null) throw new IllegalArgumentException("This is not a valid Focus backup archive.");
                BackupData data;
                try (var input = zip.getInputStream(manifest)) {
                    data = objectMapper.readValue(input, BackupData.class);
                }
                if (data.version() < 1 || data.version() > 3) {
                    throw new IllegalArgumentException("Unsupported backup version: " + data.version());
                }
                validateReferences(data, entries);
                if (existingId != null) {
                    accounts.ensurePrepared(existingId);
                    return new ProvisionedAccount(existingId, existingDisplayName(existingId, fullName), false);
                }
                String validatedName = validateNewAccountInputs(fullName, password);
                UUID createdId = accounts.create(validatedName, normalizedEmail, password);
                try {
                    accounts.prepare(createdId);
                    return new ProvisionedAccount(createdId, validatedName, true);
                } catch (RuntimeException ex) {
                    accounts.delete(createdId);
                    throw ex;
                }
            }
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private UUID authenticateExistingAccount(String normalizedEmail, String password, UUID existingId) {
        if (password == null || password.isEmpty() || password.length() > 256) {
            throw new IllegalArgumentException("Enter the current password for this registered account to replace its contents.");
        }
        UUID authenticated = accounts.authenticate(normalizedEmail, password);
        if (!existingId.equals(authenticated)) {
            throw new IllegalArgumentException("The email or password is incorrect for this registered account.");
        }
        return existingId;
    }

    private String existingDisplayName(UUID accountId, String fallbackName) {
        String existingName = accounts.fullName(accountId);
        return existingName != null ? existingName : normalizeFullNameOrDefault(fallbackName);
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.strip());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String normalizeFullNameOrDefault(String fullName) {
        if (fullName != null && !fullName.isBlank() && fullName.strip().length() <= 120) {
            return fullName.strip();
        }
        return "Focus User";
    }

    private static String validateNewAccountInputs(String fullName, String password) {
        if (fullName == null || fullName.isBlank() || fullName.strip().length() > 120) {
            throw new IllegalArgumentException("Enter your full name (up to 120 characters) to create your account on this device.");
        }
        if (password == null || password.length() < 8 || password.length() > 256
                || password.chars().noneMatch(c -> c >= 'A' && c <= 'Z')
                || password.chars().noneMatch(c -> c >= '0' && c <= '9')) {
            throw new IllegalArgumentException("Use 8–256 characters, including an uppercase letter and a number.");
        }
        return fullName.strip();
    }

    public record ProvisionedAccount(UUID id, String fullName, boolean created) {
        public ProvisionedAccount(UUID id, String fullName) {
            this(id, fullName, true);
        }
    }

    private RestoreResult restoreData(BackupData data, ZipFile zip, Map<String, ZipEntry> entries, Path destination) throws IOException {
        if (jdbc != null) lockWorkspace();
        List<Path> oldFiles = new ArrayList<>(attachments.findAll().stream()
                .map(item -> safeAttachmentPath(item.getStoredName())).toList());
        if (jdbc != null) {
            oldFiles.addAll(recycledAttachmentPaths());
        }
        List<Path> createdFiles = new ArrayList<>();
        Deque<RestoredExport> restoredExports = new ArrayDeque<>();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                boolean committed = status == STATUS_COMMITTED;
                List<Path> obsolete = committed ? oldFiles : createdFiles;
                for (Path file : obsolete) {
                    try {
                        Files.deleteIfExists(file);
                    } catch (IOException ex) {
                        LOG.warn("Could not remove obsolete attachment after backup restore", ex);
                    }
                }
                restoredExports.forEach(export -> {
                    try {
                        if (committed) {
                            if (export.original() != null) Files.deleteIfExists(export.original());
                        } else if (export.original() == null) {
                            Files.deleteIfExists(export.target());
                        } else {
                            Files.move(export.original(), export.target(), StandardCopyOption.REPLACE_EXISTING);
                        }
                    } catch (IOException ex) {
                        LOG.warn("Could not finalize restored export at {} (saved original: {})",
                                export.target(), export.original(), ex);
                    }
                });
            }
        });
        try {
            clearWorkspaceRecords();
            if (jdbc != null) {
                jdbc.update("delete from deleted_tasks");
                jdbc.update("delete from trash_operations");
            }

            Map<Long, Category> categoryMap = new HashMap<>();
            for (CategoryData item : data.categories()) {
                categoryMap.put(item.id(), restoreCategory(item));
            }

            Map<Long, Task> taskMap = new HashMap<>();
            for (TaskData item : data.tasks()) {
                taskMap.put(item.id(), restoreTask(item, required(categoryMap, item.categoryId(), "category")));
            }

            for (TaskData item : data.tasks()) {
                if (item.archivedFromTaskId() != null) {
                    Task source = taskMap.get(item.archivedFromTaskId());
                    taskMap.get(item.id()).setArchivedFromTaskId(source == null ? null : source.getId());
                }
            }
            Map<Long, ProgressUpdate> updateMap = restoreProgress(data.progressUpdates(), taskMap);
            restoreTaskHistory(data.iterations(), data.timeLogs(), taskMap, updateMap, false);
            if (data.activity() != null) {
                // Keep saved activity instead of the creation events generated by the import.
                activity.deleteAllInBatch();
                restoreActivity(data.activity(), taskMap, categoryMap, updateMap);
            }
            restoreLinks(data.links(), taskMap, updateMap);

            Files.createDirectories(attachmentRoot());
            Files.createDirectories(progressRoot());
            for (AttachmentData item : data.attachments()) {
                String storedName = UUID.randomUUID() + extension(item.originalName());
                Path target = targetAttachmentPath(storedName, item.progressUpdateId() != null);
                createdFiles.add(target);
                copyAttachment(zip, entries.get(entryName(item.id())), target);
                restoreAttachment(item, storedName, taskMap, updateMap);
            }
            attachments.flush();

            if (jdbc != null) {
                restoreTrashAndSettings(data, zip, entries, createdFiles);
            }
            restoreExports(data.exports(), zip, entries, destination, restoredExports);
        } catch (Exception ex) {
            if (ex instanceof IOException io) throw io;
            if (ex instanceof IllegalArgumentException illegal) throw illegal;
            throw new IllegalStateException("Backup restore failed", ex);
        }

        return new RestoreResult(data.categories().size(), data.tasks().size(), data.progressUpdates().size(), data.attachments().size());
    }

    @Transactional(rollbackFor = IOException.class)
    public String deleteTask(Long id) throws IOException {
        lockWorkspace();
        String name = moveTaskToTrash(id);
        recordTrashOperation("TRASHED", 1);
        return name;
    }

    private String moveTaskToTrash(Long id) throws IOException {
        jdbc.queryForList("select id from tasks where id = ? for update", Long.class, id);
        Task timerTask = tasks.findById(id).orElseThrow(() ->
                new ResourceNotFoundException("Task not found"));
        if (timerTask.getTimerStatus() != TaskTimerStatus.STOPPED && taskService != null) {
            taskService.stopTimer(id, "Task deleted");
        }
        Task task = tasks.findById(id).orElseThrow(() ->
                new ResourceNotFoundException("Task not found"));
        var taskAttachments = attachments.findByTaskIdOrderByCreatedAtDesc(id);
        var taskLinks = links.findByTaskIdOrderByCreatedAtDesc(id);
        var taskUpdates = updates.findByTaskIdOrderByRecordedAtDesc(id);
        var taskIterations = iterations.findByTaskIdOrderByIterationNumberAsc(id);
        var taskTimeLogs = timeLogs.findByTaskIdOrderByStartedAtDesc(id);
        DeletedTask deleted = new DeletedTask(taskData(task), categoryData(task.getCategory()),
                taskUpdates.stream().map(this::progressData).toList(),
                taskAttachments.stream().map(item -> new RetainedAttachment(attachmentData(item), item.getStoredName())).toList(),
                taskLinks.stream().map(this::linkData).toList(),
                activity.findByTaskIdOrderByOccurredAtDescIdDesc(id).stream()
                        .sorted(Comparator.comparing(TaskActivity::getOccurredAt).thenComparing(TaskActivity::getId))
                        .map(ActivityData::from).toList(),
                taskIterations.stream().map(IterationData::from).toList(),
                taskTimeLogs.stream().map(TimeLogData::from).toList());
        jdbc.update("insert into deleted_tasks (task_id, task_name, snapshot) values (?, ?, ?)", id, task.getName(),
                objectMapper.writeValueAsString(deleted));
        attachments.deleteAll(taskAttachments);
        links.deleteAll(taskLinks);
        updates.deleteAll(taskUpdates);
        iterations.deleteAll(taskIterations);
        timeLogs.deleteAll(taskTimeLogs);
        tasks.delete(task);
        tasks.flush();
        return task.getName();
    }

    @Transactional(rollbackFor = IOException.class)
    public Task undoTaskDeletion(Long id) throws IOException {
        RestoredTask restored = restoreTaskFromTrash(id);
        return restored == null ? null : restored.task();
    }

    @Transactional(rollbackFor = IOException.class)
    public RestoredTask restoreTaskFromTrash(Long id) throws IOException {
        lockWorkspace();
        RestoredTask restored = restoreDeletedTask(id);
        if (restored != null) recordTrashOperation("RESTORED", 1);
        return restored;
    }

    @Transactional(rollbackFor = IOException.class)
    public List<RestoredTask> restoreDeletedTasks(Set<Long> ids) throws IOException {
        lockWorkspace();
        var restored = new ArrayList<RestoredTask>();
        for (Long id : ids) {
            RestoredTask task = restoreDeletedTask(id);
            if (task != null) restored.add(task);
        }
        if (!restored.isEmpty()) recordTrashOperation("RESTORED", restored.size());
        return restored;
    }

    @Transactional(rollbackFor = IOException.class)
    public int undoTaskRestores(Set<Long> restoreActivityIds) throws IOException {
        lockWorkspace();
        int count = 0;
        for (Long activityId : restoreActivityIds) {
            var taskIds = jdbc.queryForList("""
                    select restored.task_id
                    from task_activity restored
                    join tasks on tasks.id = restored.task_id
                    where restored.id = ? and restored.action = 'RESTORED'
                      and restored.id = (select max(latest.id) from task_activity latest
                                         where latest.task_id = restored.task_id and latest.action = 'RESTORED')
                    """, Long.class, activityId);
            if (!taskIds.isEmpty()) {
                moveTaskToTrash(taskIds.get(0));
                count++;
            }
        }
        if (count > 0) recordTrashOperation("TRASHED", count);
        return count;
    }

    private RestoredTask restoreDeletedTask(Long id) throws IOException {
        var snapshots = jdbc.query("select snapshot, deleted_at from deleted_tasks where task_id = ?",
                (row, index) -> new DeletedSnapshot(row.getString("snapshot"),
                        row.getObject("deleted_at", LocalDateTime.class)), id);
        if (snapshots.isEmpty()) return null;
        DeletedSnapshot snapshot = snapshots.get(0);
        DeletedTask deleted = objectMapper.readValue(snapshot.json(), DeletedTask.class);
        CategoryData original = deleted.category();
        Category category = categories.findById(original.id()).orElseGet(() ->
                categories.findByNameIgnoreCase(original.name()).orElseGet(() -> restoreCategory(original)));
        Task task = restoreTaskAtOriginalId(id, deleted.task(), category);
        Map<Long, Task> taskMap = Map.of(id, task);
        Map<Long, ProgressUpdate> updateMap = restoreProgress(deleted.progress(), taskMap);
        restoreTaskHistory(deleted.iterations(), deleted.timeLogs(), taskMap, updateMap, true);
        if (task.getTimerStatus() != TaskTimerStatus.STOPPED && taskService != null) {
            taskService.stopTimerAt(task.getId(), "Task deleted", snapshot.deletedAt());
        }
        restoreLinks(deleted.links(), taskMap, updateMap);
        for (RetainedAttachment retained : deleted.attachments()) {
            if (!Files.isRegularFile(safeAttachmentPath(retained.storedName()))) {
                throw new IOException("A deleted task attachment is missing.");
            }
            restoreAttachment(retained.data(), retained.storedName(), taskMap, updateMap);
        }

        jdbc.update("delete from task_activity where task_id = ?", id);
        restoreActivity(deleted.activity(), taskMap, Map.of(original.id(), category), updateMap);
        activity.save(new TaskActivity(id, task.getName(), category.getId(), category.getName(), category.getColor(),
                TaskActivity.Action.DELETED, task.getStatus(), null, snapshot.deletedAt(), null));
        var restored = activity.save(new TaskActivity(id, task.getName(), category.getId(), category.getName(), category.getColor(),
                TaskActivity.Action.RESTORED, task.getStatus(), null, LocalDateTime.now(), null));
        jdbc.update("delete from deleted_tasks where task_id = ?", id);
        return new RestoredTask(task, restored.getId());
    }

    public record RestoredTask(Task task, Long activityId) {}

    private record DeletedSnapshot(String json, LocalDateTime deletedAt) {}

    @Transactional(readOnly = true)
    public List<com.productivity.framework.port.TaskTrashPort.HistoricalBoardCard> historicalBoardCards(LocalDateTime cutoff) {
        var cards = new ArrayList<com.productivity.framework.port.TaskTrashPort.HistoricalBoardCard>();
        for (String snapshot : jdbc.queryForList("select snapshot from deleted_tasks where deleted_at > ?", String.class, cutoff)) {
            try {
                var deleted = objectMapper.readValue(snapshot, DeletedTask.class);
                TaskData task = deleted.task();
                if (task.archived() && (task.archivedAt() == null || !task.archivedAt().isAfter(cutoff))) continue;
                if (task.archivedFromTaskId() != null) continue;
                var metadata = deleted.activity().stream()
                        .filter(event -> event.boardEffectiveAt() != null && !event.boardEffectiveAt().isAfter(cutoff))
                        .max(Comparator.comparing(ActivityData::boardEffectiveAt)).orElse(null);
                var iteration = deleted.iterations().stream().filter(item -> item.number() == 1
                                || (item.startedAt() != null && !item.startedAt().isAfter(cutoff)))
                        .max(Comparator.comparingInt(IterationData::number)).orElse(null);
                int number = iteration == null ? 1 : iteration.number();
                var planned = iteration != null && number < (task.iteration() != null ? task.iteration() : 1)
                        && iteration.plannedDate() != null ? iteration.plannedDate()
                        : metadata == null ? task.plannedDate() : metadata.boardPlannedDate();
                if (planned == null || planned.isAfter(cutoff.toLocalDate())) continue;
                if (metadata == null && task.createdAt() != null && task.createdAt().isAfter(cutoff)
                        && !planned.isBefore(task.createdAt().toLocalDate())) continue;

                var events = deleted.activity().stream().filter(event -> event.action() == TaskActivity.Action.STATUS_CHANGED
                                || event.action() == TaskActivity.Action.COMPLETED)
                        .sorted(Comparator.comparing(ActivityData::occurredAt)).toList();
                TaskStatus status = task.status();
                boolean changedToday = false;
                for (ActivityData event : events) {
                    if (event.occurredAt().isAfter(cutoff)) {
                        if (event.previousStatus() != null) status = event.previousStatus();
                        break;
                    }
                    if (event.status() != null) status = event.status();
                    changedToday |= event.occurredAt().toLocalDate().equals(cutoff.toLocalDate());
                }
                if (status == TaskStatus.COMPLETED && !changedToday && !planned.equals(cutoff.toLocalDate())) continue;
                long seconds = 0;
                for (TimeLogData log : deleted.timeLogs()) {
                    int owner = log.iterationNumber() == null ? deleted.iterations().stream()
                            .filter(item -> item.startedAt() != null && !item.startedAt().isAfter(log.startedAt()))
                            .mapToInt(IterationData::number).max().orElse(1) : log.iterationNumber();
                    if (owner != number) continue;
                    TaskTimeLog retained = new TaskTimeLog(null, log.startedAt(), log.endedAt(), log.durationSeconds(), log.note());
                    retained.setDailySeconds(log.dailySeconds());
                    retained.setTimerIntervals(log.timerIntervals());
                    seconds += retained.secondsThrough(cutoff);
                }
                cards.add(new com.productivity.framework.port.TaskTrashPort.HistoricalBoardCard(
                        task.id(), metadata == null ? task.name() : metadata.taskName(),
                        metadata == null ? deleted.category().id() : metadata.categoryId(),
                        metadata == null ? deleted.category().name() : metadata.categoryName(),
                        metadata == null ? deleted.category().color() : metadata.categoryColor(),
                        metadata == null || metadata.boardPriority() == null ? task.priority().name() : metadata.boardPriority(),
                        status.name(), planned, metadata == null ? task.deadline() : metadata.boardDeadline(), number, seconds));
            } catch (IOException ex) {
                LOG.warn("Could not read a historical card in Trash", ex);
            }
        }
        return cards;
    }

    public List<DeletedTaskSummary> deletedTasks() {
        return jdbc.query("select task_id, task_name, deleted_at, snapshot from deleted_tasks order by deleted_at desc, task_id desc",
                (row, index) -> {
                    String category = "";
                    String status = "";
                    try {
                        var snapshot = objectMapper.readTree(row.getString("snapshot"));
                        category = snapshot.path("category").path("name").asText("");
                        status = snapshot.path("task").path("status").asText("");
                    } catch (IOException ex) {
                        LOG.warn("Unreadable Trash snapshot for task {}", row.getLong("task_id"));
                    }
                    return new DeletedTaskSummary(row.getLong("task_id"), row.getString("task_name"),
                            row.getObject("deleted_at", LocalDateTime.class), category, status);
                });
    }

    public DeletedTaskSummary deletedTaskSummary(Long taskId) {
        return jdbc.query("select task_id, task_name, deleted_at from deleted_tasks where task_id = ?",
                (row, index) -> new DeletedTaskSummary(row.getLong("task_id"), row.getString("task_name"),
                        row.getObject("deleted_at", LocalDateTime.class), "", ""), taskId)
                .stream().findFirst().orElse(null);
    }

    private DeletedSnapshot deletedSnapshot(Long id) {
        return jdbc.query("select snapshot, deleted_at from deleted_tasks where task_id = ?",
                (row, index) -> new DeletedSnapshot(row.getString("snapshot"),
                        row.getObject("deleted_at", LocalDateTime.class)), id).stream().findFirst().orElse(null);
    }

    @Transactional(readOnly = true)
    public DeletedTaskPreview previewDeletedTask(Long id) throws IOException {
        var row = deletedSnapshot(id);
        if (row == null) return null;
        var deleted = objectMapper.readValue(row.json(), DeletedTask.class);
        var files = deleted.attachments().stream().map(RetainedAttachment::data).toList();
        var retainedLinks = deleted.links().stream().filter(link -> isWebLink(link.url())).toList();
        var events = deletedTimeline(deleted, row.deletedAt(), files, retainedLinks);
        int current = deleted.task().iteration() == null ? 1 : Math.max(1, deleted.task().iteration());
        var pastIterations = new ArrayList<RetainedIteration>();
        for (int number = 1; number < current; number++) {
            pastIterations.add(retainedIteration(deleted, events, number, current));
        }
        var lastCompleted = events.stream().filter(event -> "COMPLETED".equals(event.tone()))
                .map(DeletedEvent::time).findFirst().orElse(deleted.task().completedAt());
        return new DeletedTaskPreview(deleted.task(), deleted.category().name(), deleted.category().color(), row.deletedAt(),
                lastCompleted, retainedIteration(deleted, events, current, current), pastIterations);
    }

    @Transactional(readOnly = true)
    public TrashDownload deletedAttachment(Long taskId, Long fileId) throws IOException {
        var row = deletedSnapshot(taskId);
        if (row == null) return null;
        var deleted = objectMapper.readValue(row.json(), DeletedTask.class);
        for (var file : deleted.attachments()) {
            if (!Objects.equals(fileId, file.data().id())) continue;
            Path path = safeAttachmentPath(file.storedName());
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null;
            var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
            return new TrashDownload(SecurityUtils.sanitizeFilename(file.data().originalName()), stream);
        }
        return null;
    }

    private static boolean isWebLink(String url) {
        if (url == null) return false;
        try {
            var uri = URI.create(url);
            return uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private List<DeletedEvent> deletedTimeline(DeletedTask deleted, LocalDateTime deletedAt,
                                               List<AttachmentData> files, List<LinkData> retainedLinks) {
        var entries = new ArrayList<DeletedEvent>();
        var updatesById = new LinkedHashMap<Long, ProgressData>();
        deleted.progress().forEach(update -> updatesById.put(update.id(), update));
        var taskFiles = files.stream().filter(file -> !updatesById.containsKey(file.progressUpdateId())).toList();
        var taskLinks = retainedLinks.stream().filter(link -> !updatesById.containsKey(link.progressUpdateId())).toList();
        entries.add(new DeletedEvent(deletedAt, "Task deleted", "trash", "DELETED", "Moved to Trash.",
                null, null, deleted.task().status(), null, List.of(), List.of()));
        for (var event : deleted.activity()) {
            if (event.action() == TaskActivity.Action.SESSION && deleted.timeLogs().stream().anyMatch(session ->
                    event.occurredAt().equals(session.startedAt()) || event.occurredAt().equals(session.endedAt()))) continue;
            var update = updatesById.remove(event.progressUpdateId());
            String detail = event.previousStatus() == null ? null : "From " + event.previousStatus().getLabel();
            if (event.action() == TaskActivity.Action.DELETED) detail = "Moved to Trash.";
            boolean reopened = event.action() == TaskActivity.Action.STATUS_CHANGED
                    && event.previousStatus() == TaskStatus.COMPLETED && event.status() != TaskStatus.COMPLETED;
            String title = event.action() == TaskActivity.Action.STATUS_CHANGED && event.status() != null
                    ? "Moved to " + event.status().getLabel() : event.action().getTitle();
            entries.add(deletedEvent(event.occurredAt(), title,
                    event.action().getIcon(), reopened ? "REOPENED" : event.action().name(), detail,
                    event.note(), event.status(), update, iterationAt(deleted, event.occurredAt()), files, retainedLinks));
        }
        for (var update : updatesById.values()) {
            entries.add(deletedEvent(update.recordedAt(), "Progress updated", "chart", "PROGRESS",
                    null, null, null, update, update.iteration(), files, retainedLinks));
        }
        for (var iteration : deleted.iterations()) {
            if (iteration.completedAt() == null || entries.stream().anyMatch(entry ->
                    "COMPLETED".equals(entry.tone()) && iteration.completedAt().equals(entry.time()))) continue;
            entries.add(new DeletedEvent(iteration.completedAt(), "Task completed", "check-circle", "COMPLETED",
                    null, iteration.completionNote(), null, TaskStatus.COMPLETED, iteration.number(), List.of(), List.of()));
        }
        if (deleted.task().createdAt() != null && entries.stream().noneMatch(entry -> "CREATED".equals(entry.tone()))) {
            entries.add(new DeletedEvent(deleted.task().createdAt(), "Task created", "plus", "CREATED",
                    null, null, null, null, 1, List.of(), List.of()));
        }
        if (!taskFiles.isEmpty() || !taskLinks.isEmpty()) {
            Map<Integer, List<AttachmentData>> filesByIter = new LinkedHashMap<>();
            for (AttachmentData file : taskFiles) {
                int iter = file.iterationNumber() != null ? file.iterationNumber()
                        : Objects.requireNonNullElse(iterationAt(deleted, file.createdAt()), 1);
                filesByIter.computeIfAbsent(iter, unused -> new ArrayList<>()).add(file);
            }
            Map<Integer, List<LinkData>> linksByIter = new LinkedHashMap<>();
            for (LinkData link : taskLinks) {
                int iter = link.iterationNumber() != null ? link.iterationNumber()
                        : Objects.requireNonNullElse(iterationAt(deleted, link.createdAt()), 1);
                linksByIter.computeIfAbsent(iter, unused -> new ArrayList<>()).add(link);
            }
            Set<Integer> allIters = new java.util.TreeSet<>();
            allIters.addAll(filesByIter.keySet());
            allIters.addAll(linksByIter.keySet());
            for (int iter : allIters) {
                DeletedEvent target = entries.stream()
                        .filter(event -> iter == 1
                                ? "CREATED".equals(event.tone())
                                : ("REOPENED".equals(event.tone()) && Objects.equals(event.iteration(), iter)))
                        .findFirst()
                        .orElseGet(() -> entries.stream()
                                .filter(event -> Objects.equals(event.iteration(), iter))
                                .findFirst()
                                .orElse(entries.get(0)));
                var entryFiles = new ArrayList<>(target.files());
                entryFiles.addAll(filesByIter.getOrDefault(iter, List.of()));
                var entryLinks = new ArrayList<>(target.links());
                entryLinks.addAll(linksByIter.getOrDefault(iter, List.of()));
                entries.set(entries.indexOf(target), new DeletedEvent(target.time(), target.title(), target.icon(), target.tone(),
                        target.detail(), target.notes(), target.reminder(), target.status(), target.iteration(), entryFiles, entryLinks));
            }
        }
        entries.sort(Comparator.comparing(DeletedEvent::time).reversed());
        return List.copyOf(entries);
    }

    private Integer iterationAt(DeletedTask deleted, LocalDateTime time) {
        return deleted.iterations().stream()
                .filter(iteration -> iteration.startedAt() != null && !iteration.startedAt().isAfter(time))
                .map(IterationData::number).max(Integer::compareTo).orElse(null);
    }

    private RetainedIteration retainedIteration(DeletedTask deleted, List<DeletedEvent> events, int number, int current) {
        var iteration = deleted.iterations().stream().filter(item -> item.number() == number).findFirst().orElse(null);
        var entries = events.stream().filter(event -> event.iteration() == null
                ? ("DELETED".equals(event.tone()) ? number == current : number == 1)
                : event.iteration() == number || (number == current && event.iteration() > current)).toList();
        var groups = new LinkedHashMap<Integer, List<TimeLogData>>();
        for (var session : deleted.timeLogs()) {
            if (!Objects.equals(Objects.requireNonNullElse(iterationAt(deleted, session.startedAt()), 1), number)) continue;
            int position = 0;
            for (var entry : entries) {
                if (entry.time().isBefore(session.endedAt())
                        || (entry.time().equals(session.endedAt()) && !("COMPLETED".equals(entry.tone())))) break;
                position++;
            }
            groups.computeIfAbsent(position, unused -> new ArrayList<>()).add(session);
        }
        var workSessions = new LinkedHashMap<Integer, RetainedWorkSessions>();
        groups.forEach((position, sessions) -> {
            sessions.sort(Comparator.comparing(TimeLogData::endedAt).reversed());
            long total = sessions.stream().mapToLong(TimeLogData::durationSeconds).sum();
            workSessions.put(position, new RetainedWorkSessions(sessions, Task.formatSeconds(total)));
        });
        return new RetainedIteration(number, iteration == null ? null : iteration.completedAt(),
                iteration == null ? null : iteration.completionNote(), iteration == null ? null : iteration.taskNotes(),
                entries, workSessions);
    }

    private DeletedEvent deletedEvent(LocalDateTime time, String title, String icon, String tone, String detail,
                                      String note, TaskStatus status, ProgressData update, Integer iteration, List<AttachmentData> files,
                                      List<LinkData> retainedLinks) {
        if (update == null) return new DeletedEvent(time, title, icon, tone, detail, note, null, status,
                iteration, List.of(), List.of());
        String notes = note == null || note.isBlank() || Objects.equals(note, update.description())
                ? update.description() : note + "\n" + Objects.toString(update.description(), "");
        return new DeletedEvent(time, title, icon, tone, detail, notes, update.reminder(), status, update.iteration(),
                files.stream().filter(file -> Objects.equals(update.id(), file.progressUpdateId())).toList(),
                retainedLinks.stream().filter(link -> Objects.equals(update.id(), link.progressUpdateId())).toList());
    }

    @Transactional(rollbackFor = IOException.class)
    public int purgeSelectedDeletedTasks(Set<Long> ids) throws IOException {
        lockWorkspace();
        return purgeDeletedTaskRows(ids);
    }

    private int purgeDeletedTaskRows(Set<Long> ids) throws IOException {
        Set<Path> files = new LinkedHashSet<>();
        if (ids.isEmpty()) return 0;
        var entries = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc)
                .queryForList("select task_id, snapshot from deleted_tasks where task_id in (:ids)", Map.of("ids", ids));
        for (var entry : entries) {
            addRecycledAttachmentPaths(files, (String) entry.get("snapshot"));
            jdbc.update("delete from task_activity where task_id = ?", entry.get("task_id"));
            jdbc.update("delete from deleted_tasks where task_id = ?", entry.get("task_id"));
        }
        if (!files.isEmpty()) {
            trashFiles.enqueue(files);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        trashFiles.retry();
                    } catch (RuntimeException ex) {
                        LOG.warn("Trash attachment cleanup remains queued", ex);
                    }
                }
            });
        }
        if (!entries.isEmpty()) recordTrashOperation("PURGED", entries.size());
        return entries.size();
    }

    private void recordTrashOperation(String action, int count) {
        jdbc.update("insert into trash_operations (action, task_count) values (?, ?)", action, count);
    }

    public List<TrashOperation> trashOperations() {
        return jdbc.query("select action, task_count, occurred_at from trash_operations order by id desc limit 100",
                (row, index) -> new TrashOperation(row.getString("action"), row.getInt("task_count"),
                        row.getObject("occurred_at", LocalDateTime.class)));
    }

    public TrashMetrics trashMetrics() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(30);
        return new TrashMetrics(
                queryOperationCountSince("TRASHED", cutoff),
                queryOperationCountSince("RESTORED", cutoff),
                queryPermanentlyDeletedCount());
    }

    private int queryOperationCountSince(String action, LocalDateTime cutoff) {
        Integer count = jdbc.queryForObject(
                "select coalesce(sum(task_count), 0) from trash_operations where action = ? and occurred_at >= ?",
                Integer.class, action, cutoff);
        return count != null ? count : 0;
    }

    @Transactional
    public int resetPermanentlyDeletedCount() {
        lockWorkspace();
        int previous = queryPermanentlyDeletedCount();
        Long currentResetId = jdbc.queryForObject(
                "select purged_reset_after_id from workspace_settings where id = 1", Long.class);
        Long maxId = jdbc.queryForObject("select coalesce(max(id), 0) from trash_operations", Long.class);
        long nextResetId = Math.max(currentResetId != null ? currentResetId : 0L, maxId != null ? maxId : 0L);
        jdbc.update("update workspace_settings set purged_reset_after_id = ? where id = 1", nextResetId);
        return previous;
    }

    private int queryPermanentlyDeletedCount() {
        Integer purged = jdbc.queryForObject("""
                select coalesce(sum(task_count), 0)
                from trash_operations
                where action = 'PURGED'
                  and id > (select purged_reset_after_id from workspace_settings where id = 1)
                """, Integer.class);
        return purged != null ? purged : 0;
    }

    private void lockWorkspace() {
        jdbc.queryForList("select id from workspace_settings where id = 1 for update", Integer.class);
    }

    private List<Path> recycledAttachmentPaths() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String snapshot : jdbc.queryForList("select snapshot from deleted_tasks", String.class)) {
            addRecycledAttachmentPaths(files, snapshot);
        }
        return files;
    }

    private void addRecycledAttachmentPaths(Collection<Path> files, String snapshot) throws IOException {
        DeletedTask deleted = objectMapper.readValue(snapshot, DeletedTask.class);
        for (RetainedAttachment retained : deleted.attachments()) {
            files.add(targetAttachmentPath(retained.storedName(), false));
            files.add(targetAttachmentPath(retained.storedName(), true));
        }
    }

    private Category restoreCategory(CategoryData item) {
        Category category = new Category();
        category.setName(item.name());
        category.setColor(item.color());
        if (CategoryIcon.isKnown(item.icon())) category.setIcon(item.icon());
        category.setArchived(item.archived());
        category.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
        return categories.save(category);
    }

    private Task restoreTaskAtOriginalId(Long id, TaskData item, Category category) {
        // The snapshot was written from an existing task. Insert its reserved identity explicitly.
        Task task = taskFromSnapshot(item, category);
        categories.flush();
        jdbc.update("""
                insert into tasks (id, name, description, planned_date, deadline, status, priority, category_id,
                  completed_at, completion_note, iteration, archived, starred, starred_at, board_position,
                  total_time_spent_seconds, timer_status, timer_started_at, timer_session_started_at,
                  timer_session_note, timer_accumulated_seconds, timer_daily_seconds, timer_intervals,
                  created_at, updated_at, archived_from_task_id, archived_at, board_position_date,
                  category_board_position, category_board_position_date)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, task.getName(), task.getDescription(), task.getPlannedDate(), task.getDeadline(),
                task.getStatus().name(), task.getPriority().name(), category.getId(), task.getCompletedAt(),
                task.getCompletionNote(), task.getIteration(), task.isArchived(), task.isStarred(),
                task.getStarredAt(), task.getBoardPosition(), task.getTotalTimeSpentSeconds(),
                task.getTimerStatus().name(), task.getTimerStartedAt(), task.getTimerSessionStartedAt(),
                task.getTimerSessionNote(), task.getTimerAccumulatedSeconds(),
                new TimerDailySeconds().convertToDatabaseColumn(item.timerDailySeconds()),
                new TimerInterval.Converter().convertToDatabaseColumn(task.getTimerIntervals()),
                task.getCreatedAt(), task.getUpdatedAt(), task.getArchivedFromTaskId(), task.getArchivedAt(), task.getBoardPositionDate(),
                task.getCategoryBoardPosition(), task.getCategoryBoardPositionDate());
        return tasks.findById(id).orElseThrow();
    }

    private Task restoreTask(TaskData item, Category category) {
        return tasks.save(taskFromSnapshot(item, category));
    }

    private Task taskFromSnapshot(TaskData item, Category category) {
        Task task = new Task();
        task.setName(item.name());
        task.setDescription(item.description());
        task.setPlannedDate(item.plannedDate());
        task.setDeadline(item.deadline());
        task.setStatus(item.status());
        task.setPriority(item.priority());
        task.setCategory(category);
        task.setCompletedAt(item.completedAt());
        task.setCompletionNote(item.completionNote());
        task.setArchived(item.archived());
        task.setArchivedAt(item.archivedAt());
        task.setArchivedFromTaskId(item.archivedFromTaskId());
        task.setStarred(Boolean.TRUE.equals(item.starred()));
        task.setStarredAt(Boolean.TRUE.equals(item.starred()) ? item.starredAt() : null);
        task.setIteration(item.iteration() != null ? item.iteration() : 1);
        task.setBoardPosition(item.boardPosition());
        task.setBoardPositionDate(item.boardPositionDate());
        task.setCategoryBoardPosition(item.categoryBoardPosition(), item.categoryBoardPositionDate());
        task.setTotalTimeSpentSeconds(item.totalTimeSpentSeconds());
        task.setTimerStatus(item.timerStatus());
        task.setTimerStartedAt(item.timerStartedAt());
        task.setTimerSessionStartedAt(item.timerSessionStartedAt());
        task.setTimerSessionNote(item.timerSessionNote());
        task.setTimerAccumulatedSeconds(item.timerAccumulatedSeconds());
        task.setTimerDailySeconds(item.timerDailySeconds());
        task.setTimerIntervals(item.timerIntervals());
        task.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
        return task;
    }

    private Map<Long, ProgressUpdate> restoreProgress(List<ProgressData> records, Map<Long, Task> taskMap) {
        Map<Long, ProgressUpdate> updateMap = new HashMap<>();
        for (ProgressData item : records) {
            ProgressUpdate update = new ProgressUpdate();
            update.setTask(required(taskMap, item.taskId(), "task"));
            update.setDescription(item.description());
            update.setReminder(item.reminder());
            update.setRecordedAt(item.recordedAt());
            update.setIteration(item.iteration() != null ? item.iteration() : 1);
            update.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
            updateMap.put(item.id(), updates.save(update));
        }
        return updateMap;
    }

    private void restoreTaskHistory(List<IterationData> iterationData, List<TimeLogData> logData, Map<Long, Task> taskMap, Map<Long, ProgressUpdate> updateMap, boolean preserveIterationIds) {
        for (IterationData item : iterationData == null ? List.<IterationData>of() : iterationData) {
            Task owner = required(taskMap, item.taskId(), "task");
            if (preserveIterationIds && item.id() != null) {
                jdbc.update("""
                        insert into task_iterations (id, task_id, iteration_number, started_at, completed_at,
                            completion_note, task_notes, planned_date, deadline, created_at, updated_at, original_iteration_number)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, item.id(), owner.getId(), item.number(), item.startedAt(), item.completedAt(),
                        item.completionNote(), item.taskNotes(), item.plannedDate(), item.deadline(),
                        item.createdAt(), item.updatedAt(), item.originalIterationNumber());
                continue;
            }
            TaskIteration iteration = new TaskIteration();
            iteration.setTask(owner);
            iteration.setIterationNumber(item.number());
            iteration.setOriginalIterationNumber(item.originalIterationNumber());
            iteration.setStartedAt(item.startedAt());
            iteration.setCompletedAt(item.completedAt());
            iteration.setCompletionNote(item.completionNote());
            iteration.setTaskNotes(item.taskNotes());
            iteration.setPlannedDate(item.plannedDate());
            iteration.setDeadline(item.deadline());
            iteration.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
            iterations.save(iteration);
        }
        for (TimeLogData item : logData == null ? List.<TimeLogData>of() : logData) {
            TaskTimeLog log = new TaskTimeLog(required(taskMap, item.taskId(), "task"), item.startedAt(),
                    item.endedAt(), item.durationSeconds(), item.note());
            if (item.dailySeconds() != null) log.setDailySeconds(item.dailySeconds());
            log.setProgressUpdateId(restoreProgressId(updateMap, item.progressUpdateId(), log.getTask().getId()));
            log.setTimerIntervals(item.timerIntervals());
            log.setIterationNumber(item.iterationNumber());
            log.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
            timeLogs.save(log);
        }
    }

    private void restoreActivity(List<ActivityData> records, Map<Long, Task> taskMap, Map<Long, Category> categoryMap,
                                 Map<Long, ProgressUpdate> updateMap) {
        Map<Long, Long> historicalIds = new HashMap<>();
        for (ActivityData item : records) {
            Task task = taskMap.get(item.taskId());
            Long taskId = task == null
                    ? historicalIds.computeIfAbsent(item.taskId(), ignored -> -1L - historicalIds.size())
                    : task.getId();
            Category category = categoryMap.get(item.categoryId());
            Long categoryId = category == null ? 0L : category.getId();
            TaskActivity restored = new TaskActivity(taskId, item.taskName(), categoryId, item.categoryName(),
                    item.categoryColor(), item.action(), item.status(), item.previousStatus(),
                    item.occurredAt(), item.note());
            restored.setProgressUpdateId(restoreProgressId(updateMap, item.progressUpdateId(), taskId));
            restored.setBoardDetails(item.boardEffectiveAt(), item.boardPlannedDate(), item.boardDeadline(), item.boardPriority());
            activity.save(restored);
        }
    }

    private void restoreLinks(List<LinkData> records, Map<Long, Task> taskMap, Map<Long, ProgressUpdate> updateMap) {
        for (LinkData item : records) {
            ReferenceLink link = new ReferenceLink();
            Long taskId = required(taskMap, item.taskId(), "task").getId();
            link.setTaskId(taskId);
            link.setProgressUpdateId(restoreProgressId(updateMap, item.progressUpdateId(), taskId));
            link.setIterationNumber(item.iterationNumber());
            link.setLabel(item.label());
            link.setUrl(item.url());
            link.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
            links.save(link);
        }
    }

    private void restoreAttachment(AttachmentData item, String storedName, Map<Long, Task> taskMap,
                                   Map<Long, ProgressUpdate> updateMap) {
        Attachment attachment = new Attachment();
        Long taskId = required(taskMap, item.taskId(), "task").getId();
        attachment.setTaskId(taskId);
        attachment.setProgressUpdateId(restoreProgressId(updateMap, item.progressUpdateId(), taskId));
        attachment.setIterationNumber(item.iterationNumber());
        attachment.setOriginalName(item.originalName());
        attachment.setStoredName(storedName);
        attachment.setContentType(item.contentType());
        attachment.setSizeBytes(item.sizeBytes());
        attachment.restoreAuditTimestamps(item.createdAt(), item.updatedAt());
        attachments.save(attachment);
    }

    private Long restoreProgressId(Map<Long, ProgressUpdate> updateMap, Long progressId, Long taskId) {
        if (progressId == null) return null;
        ProgressUpdate update = required(updateMap, progressId, "progress update");
        if (!update.getTask().getId().equals(taskId)) {
            throw new IllegalArgumentException("Progress update belongs to a different task");
        }
        return update.getId();
    }

    @Transactional(rollbackFor = IOException.class)
    public void resetWorkspace() throws IOException {
        lockWorkspace();
        Set<Path> files = new LinkedHashSet<>(recycledAttachmentPaths());
        for (Attachment item : attachments.findAll()) {
            files.add(SecurityUtils.validatePathWithinRoot(attachmentRoot().resolve(item.getStoredName()), attachmentRoot()));
            files.add(SecurityUtils.validatePathWithinRoot(progressRoot().resolve(item.getStoredName()), progressRoot()));
        }
        for (Path directory : List.of(attachmentRoot(), progressRoot())) {
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var entries = Files.list(directory)) {
                entries.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        .filter(path -> path.getFileName().toString().matches(
                                "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?:[.].+)?"))
                        .forEach(files::add);
            }
        }

        clearWorkspaceRecords();
        jdbc.update("delete from deleted_tasks");
        jdbc.update("delete from trash_operations");
        jdbc.update("delete from work_holidays");
        jdbc.update("delete from remember_items");
        jdbc.update("delete from remember_collections");
        jdbc.update("delete from remember_vault_files");
        jdbc.update("delete from remember_vault_entries");
        jdbc.update("delete from remember_vault_config");
        jdbc.update("""
                update workspace_settings
                set demo_seed_disabled = true,
                    purged_reset_after_id = 0,
                    theme_preference = 'auto',
                    sidebar_collapsed = false,
                    ui_preferences = '{}',
                    max_upload_bytes = -1,
                    inactivity_reminders = true,
                    working_days = 31,
                    inactivity_snoozed_on = null,
                    work_check_in = default,
                    check_in_skipped_on = default,
                    minimum_inactive_days = default,
                    annual_entitlement = default,
                    sick_entitlement = default,
                    casual_entitlement = default,
                    allow_wfh_alternative = default,
                    check_in_reminder = default,
                    pending_leave_reminder = default,
                    inactive_day_reminder = default,
                    work_location_choices = default,
                    inactivity_reason_choices = default
                where id = 1
                """);
        removeFilesAfterCommit(files);
    }

    private void removeFilesAfterCommit(Set<Path> files) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                IOException failure = null;
                for (Path file : files) {
                    try {
                        Files.deleteIfExists(file);
                    } catch (IOException ex) {
                        if (failure == null) failure = ex;
                        else failure.addSuppressed(ex);
                    }
                }
                if (failure != null) throw new UncheckedIOException(failure);
            }
        });
    }

    private void clearWorkspaceRecords() {
        attachments.deleteAllInBatch();
        links.deleteAllInBatch();
        updates.deleteAllInBatch();
        timeLogs.deleteAllInBatch();
        iterations.deleteAllInBatch();
        tasks.deleteAllInBatch();
        activity.deleteAllInBatch();
        if (jdbc != null) {
            jdbc.update("delete from daily_work_log");
            jdbc.update("delete from leave_requests");
        }
        categories.deleteAllInBatch();
    }

    private Map<String, ZipEntry> readEntries(ZipFile zip) {
        Map<String, ZipEntry> entries = new LinkedHashMap<>();
        var archiveEntries = zip.entries();
        while (archiveEntries.hasMoreElements()) {
            ZipEntry entry = archiveEntries.nextElement();
            if (entry.isDirectory()) continue;
            String name = entry.getName();
            if (name.contains("..") || name.startsWith("/") || name.contains("\\") || entries.containsKey(name)) {
                throw new IllegalArgumentException("Backup contains an invalid entry");
            }
            if (!SecurityPolicyRegistry.getInstance().matchesRegex("backup-entry", name)) {
                throw new IllegalArgumentException("Backup contains an unexpected entry: " + name);
            }
            if (entries.size() >= MAX_BACKUP_ENTRIES) {
                throw new BackupEntryLimitException();
            }
            entries.put(name, entry);
        }
        return entries;
    }

    private void copyAttachment(ZipFile zip, ZipEntry entry, Path target) throws IOException {
        try (var input = new CheckedInputStream(zip.getInputStream(entry), new CRC32());
             var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
            byte[] buffer = new byte[8192];
            long remaining = entry.getSize();
            int read;
            while ((read = input.read(buffer)) != -1) {
                remaining -= read;
                if (remaining < 0) throw new IOException("Attachment exceeds its declared size.");
                output.write(buffer, 0, read);
            }
            if (remaining != 0 || input.getChecksum().getValue() != entry.getCrc()) {
                throw new IOException("Backup contains a damaged attachment.");
            }
        }
    }

    private void validateReferences(BackupData data, Map<String, ZipEntry> entries) {
        Map<Long, CategoryData> categoryIds = index(data.categories());
        Map<Long, TaskData> taskIds = index(data.tasks());
        Map<Long, ProgressData> progressIds = index(data.progressUpdates());
        if (data.activity() != null) {
            for (ActivityData item : data.activity()) {
                if (item == null || item.taskId() == null || item.categoryId() == null
                        || item.action() == null || item.occurredAt() == null || item.categoryColor() == null
                        || !item.categoryColor().matches("#[0-9a-fA-F]{6}")) {
                    throw new IllegalArgumentException("Backup contains invalid task activity");
                }
            }
        }
        data.tasks().forEach(item -> required(categoryIds, item.categoryId(), "category"));
        data.progressUpdates().forEach(item -> required(taskIds, item.taskId(), "task"));
        data.links().forEach(item -> required(taskIds, item.taskId(), "task"));
        data.attachments().forEach(item -> {
            required(taskIds, item.taskId(), "task");
            if (item.progressUpdateId() != null) required(progressIds, item.progressUpdateId(), "progress update");
            ZipEntry entry = entries.get(entryName(item.id()));
            if (entry == null) throw new IllegalArgumentException("Backup is missing an attachment file");
            if (entry.getSize() < 0 || entry.getSize() != item.sizeBytes()) {
                throw new IllegalArgumentException("Backup attachment size does not match its manifest.");
            }
        });
        if (data.deletedTasks() != null) {
            for (DeletedTaskArchiveData deleted : data.deletedTasks()) {
                if (deleted == null || deleted.taskId() == null || deleted.snapshot() == null) {
                    throw new IllegalArgumentException("Backup contains invalid Trash data.");
                }
                if (deleted.files() != null) {
                    for (DeletedAttachmentFile file : deleted.files()) {
                        ZipEntry entry = file == null ? null : entries.get(file.entryName());
                        if (entry == null || entry.getSize() < 0 || entry.getSize() != file.sizeBytes()) {
                            throw new IllegalArgumentException("Backup is missing or has a damaged Trash attachment.");
                        }
                    }
                }
            }
        }
        if (data.exports() != null) {
            for (ExportFileData exp : data.exports()) {
                if (exp == null || exp.relativePath() == null || exp.relativePath().isBlank()
                        || exp.relativePath().contains("..") || exp.relativePath().contains("\\")
                        || exp.relativePath().startsWith("/")) {
                    throw new IllegalArgumentException("Backup contains an invalid export path.");
                }
                ZipEntry entry = entries.get(exp.entryName());
                if (entry == null || entry.getSize() < 0 || entry.getSize() != exp.sizeBytes()) {
                    throw new IllegalArgumentException("Backup is missing or has a damaged export file.");
                }
            }
        }
    }

    private <T extends Identified> Map<Long, T> index(List<T> items) {
        Map<Long, T> result = new HashMap<>();
        for (T item : items) {
            if (item.id() == null || result.put(item.id(), item) != null) throw new IllegalArgumentException("Backup contains duplicate identifiers");
        }
        return result;
    }

    private <T> T required(Map<Long, T> map, Long id, String type) {
        T value = map.get(id);
        if (value == null) throw new IllegalArgumentException("Backup references a missing " + type);
        return value;
    }

    private Path safeAttachmentPath(String storedName) {
        Path taskPath = SecurityUtils.validatePathWithinRoot(attachmentRoot().resolve(storedName), attachmentRoot());
        Path progPath = SecurityUtils.validatePathWithinRoot(progressRoot().resolve(storedName), progressRoot());
        if (Files.isRegularFile(progPath)) return progPath;
        if (Files.isRegularFile(taskPath)) return taskPath;
        return taskPath;
    }

    private Path targetAttachmentPath(String storedName, boolean isProgress) {
        Path targetDir = isProgress ? progressRoot() : attachmentRoot();
        return SecurityUtils.validatePathWithinRoot(targetDir.resolve(storedName), targetDir);
    }

    private String extension(String originalName) {
        int dot = originalName == null ? -1 : originalName.lastIndexOf('.');
        return dot < 0 ? "" : originalName.substring(dot).toLowerCase();
    }

    private String entryName(Long id) { return "attachments/" + id + ".bin"; }

    private CategoryData categoryData(Category value) { return new CategoryData(value.getId(), value.getName(), value.getColor(), value.isArchived(), value.getCreatedAt(), value.getUpdatedAt(), value.getIcon()); }
    private TaskData taskData(Task value) {
        return new TaskData(value.getId(), value.getCategory().getId(), value.getName(), value.getDescription(),
                value.getPlannedDate(), value.getDeadline(), value.getStatus(), value.getPriority(),
                value.getCompletedAt(), value.getCompletionNote(), value.getIteration(), value.isArchived(),
                value.getCreatedAt(), value.getUpdatedAt(), value.getBoardPosition(), value.getTotalTimeSpentSeconds(),
                value.getTimerStatus(), value.getTimerStartedAt(), value.getTimerSessionStartedAt(),
                value.getTimerAccumulatedSeconds(), value.getTimerDailySeconds(), value.getTimerIntervals(),
                value.isStarred(), value.getStarredAt(), value.getTimerSessionNote(), value.getArchivedFromTaskId(),
                value.getArchivedAt(), value.getBoardPositionDate(), value.getCategoryBoardPosition(), value.getCategoryBoardPositionDate());
    }
    private ProgressData progressData(ProgressUpdate value) { return new ProgressData(value.getId(), value.getTask().getId(), value.getDescription(), value.getReminder(), value.getRecordedAt(), value.getIteration(), value.getCreatedAt(), value.getUpdatedAt()); }
    private AttachmentData attachmentData(Attachment value) { return new AttachmentData(value.getId(), value.getTaskId(), value.getProgressUpdateId(), value.getIterationNumber(), value.getOriginalName(), value.getContentType(), value.getSizeBytes(), value.getCreatedAt(), value.getUpdatedAt()); }
    private LinkData linkData(ReferenceLink value) { return new LinkData(value.getId(), value.getTaskId(), value.getLabel(), value.getUrl(), value.getCreatedAt(), value.getUpdatedAt(), value.getProgressUpdateId(), value.getIterationNumber()); }

    private List<DeletedTaskArchiveData> collectDeletedTasksForBackup(List<StagedFileEntry> extraEntries) throws IOException {
        var rows = jdbc.query("select task_id, task_name, deleted_at, snapshot from deleted_tasks order by deleted_at desc, task_id desc",
                (row, idx) -> new DeletedTaskRow(row.getLong("task_id"), row.getString("task_name"),
                        row.getObject("deleted_at", LocalDateTime.class), row.getString("snapshot")));
        List<DeletedTaskArchiveData> result = new ArrayList<>();
        for (DeletedTaskRow row : rows) {
            DeletedTask parsed = objectMapper.readValue(row.snapshot(), DeletedTask.class);
            List<DeletedAttachmentFile> files = new ArrayList<>();
            int fileIdx = 0;
            for (RetainedAttachment retained : parsed.attachments()) {
                Path path = safeAttachmentPath(retained.storedName());
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Missing Trash attachment file: " + retained.data().originalName());
                }
                String entry = "trash-attachments/" + row.taskId() + "-" + (++fileIdx) + ".bin";
                extraEntries.add(new StagedFileEntry(entry, path));
                files.add(new DeletedAttachmentFile(retained.storedName(),
                        retained.data().progressUpdateId() != null, entry, Files.size(path)));
            }
            result.add(new DeletedTaskArchiveData(row.taskId(), row.taskName(), row.deletedAt(), row.snapshot(), files));
        }
        return result;
    }

    private List<TrashOperation> collectTrashOperationsForBackup() {
        return jdbc.query("select action, task_count, occurred_at from trash_operations order by id asc",
                (row, idx) -> new TrashOperation(row.getString("action"), row.getInt("task_count"),
                        row.getObject("occurred_at", LocalDateTime.class)));
    }

    private WorkspaceSettingsData readWorkspaceSettingsForBackup() {
        try {
            var rows = jdbc.query("""
                    select demo_seed_disabled, purged_reset_after_id, theme_preference, sidebar_collapsed, ui_preferences, max_upload_bytes
                    from workspace_settings where id = 1
                    """, (row, idx) -> new WorkspaceSettingsData(
                    row.getBoolean("demo_seed_disabled"),
                    row.getLong("purged_reset_after_id"),
                    row.getString("theme_preference"),
                    row.getBoolean("sidebar_collapsed"),
                    row.getString("ui_preferences"),
                    row.getObject("max_upload_bytes", Long.class)));
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ex) {
            return null;
        }
    }

    private List<ExportFileData> collectExportsForBackup(List<StagedFileEntry> extraEntries) throws IOException {
        if (focusStorage == null || focusStorage.location() == null) return List.of();
        Path exportsRoot = focusStorage.workspaceFolder(focusStorage.location()).resolve("Exports");
        if (!Files.isDirectory(exportsRoot, LinkOption.NOFOLLOW_LINKS)) return List.of();
        List<ExportFileData> files = new ArrayList<>();
        int index = 0;
        try (var walk = Files.walk(exportsRoot)) {
            for (Path path : (Iterable<Path>) walk::iterator) {
                if (Files.isSymbolicLink(path)) throw new IOException("Exports folder contains a symbolic link: " + path);
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String rel = exportsRoot.relativize(path).toString().replace(File.separatorChar, '/');
                String entry = "exports/" + (++index) + ".bin";
                extraEntries.add(new StagedFileEntry(entry, path));
                files.add(new ExportFileData(rel, entry, Files.size(path)));
            }
        }
        return files;
    }

    private void restoreTrashAndSettings(BackupData data, ZipFile zip, Map<String, ZipEntry> entries,
                                         List<Path> createdFiles) throws IOException {
        if (data.deletedTasks() != null) {
            for (DeletedTaskArchiveData deleted : data.deletedTasks()) {
                DeletedTask parsed = objectMapper.readValue(deleted.snapshot(), DeletedTask.class);
                Map<String, String> storedMapping = new HashMap<>();
                if (deleted.files() != null) {
                    for (DeletedAttachmentFile file : deleted.files()) {
                        String newStoredName = UUID.randomUUID() + extension(file.storedName());
                        Path target = targetAttachmentPath(newStoredName, file.progressFile());
                        createdFiles.add(target);
                        copyAttachment(zip, entries.get(file.entryName()), target);
                        storedMapping.put(file.storedName(), newStoredName);
                    }
                }
                List<RetainedAttachment> updatedAttachments = parsed.attachments().stream()
                        .map(att -> new RetainedAttachment(att.data(),
                                storedMapping.getOrDefault(att.storedName(), att.storedName())))
                        .toList();
                DeletedTask updatedSnapshot = new DeletedTask(parsed.task(), parsed.category(), parsed.progress(),
                        updatedAttachments, parsed.links(), parsed.activity(), parsed.iterations(), parsed.timeLogs());
                jdbc.update("insert into deleted_tasks (task_id, task_name, deleted_at, snapshot) values (?, ?, ?, ?)",
                        deleted.taskId(), deleted.taskName(), deleted.deletedAt(),
                        objectMapper.writeValueAsString(updatedSnapshot));
            }
        }
        if (data.trashOperations() != null) {
            for (TrashOperation op : data.trashOperations()) {
                jdbc.update("insert into trash_operations (action, task_count, occurred_at) values (?, ?, ?)",
                        op.action(), op.count(), op.occurredAt());
            }
        }
        if (data.workspaceSettings() != null) {
            WorkspaceSettingsData ws = data.workspaceSettings();
            Integer count = jdbc.queryForObject("select count(*) from workspace_settings where id = 1", Integer.class);
            if (count == null || count == 0) {
                jdbc.update("insert into workspace_settings (id, demo_seed_disabled) values (1, ?)", ws.demoSeedDisabled());
            } else {
                jdbc.update("update workspace_settings set demo_seed_disabled = ?, purged_reset_after_id = ? where id = 1",
                        ws.demoSeedDisabled(), ws.purgedResetAfterId());
            }
            if (preferences != null) {
                preferences.restorePreferences(ws.themePreference(), ws.sidebarCollapsed(), ws.uiPreferences(),
                        ws.maxUploadBytes());
            }
        }
    }

    private void restoreExports(List<ExportFileData> exports, ZipFile zip, Map<String, ZipEntry> entries,
                                Path destination, Deque<RestoredExport> restoredExports) throws IOException {
        if (exports == null || exports.isEmpty() || focusStorage == null) return;
        Path location = destination != null ? destination : focusStorage.location();
        if (location == null) return;
        Path exportsRoot = focusStorage.workspaceFolder(location).resolve("Exports");
        Files.createDirectories(exportsRoot);
        boolean windowsHost = File.separatorChar == '\\';
        for (ExportFileData exp : exports) {
            String rel = windowsHost ? AccountArchive.sanitizeRelativePathForWindows(exp.relativePath()) : exp.relativePath();
            Path target = SecurityUtils.validatePathWithinRoot(exportsRoot.resolve(rel), exportsRoot);
            Files.createDirectories(target.getParent());
            Path staged = target.resolveSibling(".focus-restore-" + UUID.randomUUID());
            try {
                copyAttachment(zip, entries.get(exp.entryName()), staged);
                Path original = null;
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("The export destination is not a regular file.");
                    }
                    original = target.resolveSibling(".focus-restore-" + UUID.randomUUID());
                    Files.move(target, original);
                    restoredExports.addFirst(new RestoredExport(target, original));
                }
                Files.move(staged, target);
                if (original == null) restoredExports.addFirst(new RestoredExport(target, null));
            } finally {
                Files.deleteIfExists(staged);
            }
        }
    }

    private record RestoredExport(Path target, Path original) {}
    private record StagedFileEntry(String entryName, Path path) {}
    private record DeletedTaskRow(Long taskId, String taskName, LocalDateTime deletedAt, String snapshot) {}
    public record DeletedAttachmentFile(String storedName, boolean progressFile, String entryName, long sizeBytes) {}
    public record DeletedTaskArchiveData(Long taskId, String taskName, LocalDateTime deletedAt,
                                         String snapshot, List<DeletedAttachmentFile> files) {}
    public record WorkspaceSettingsData(boolean demoSeedDisabled, long purgedResetAfterId,
                                        String themePreference, boolean sidebarCollapsed, String uiPreferences,
                                        Long maxUploadBytes) {
        public WorkspaceSettingsData(boolean demoSeedDisabled, long purgedResetAfterId,
                                     String themePreference, boolean sidebarCollapsed, String uiPreferences) {
            this(demoSeedDisabled, purgedResetAfterId, themePreference, sidebarCollapsed, uiPreferences, -1L);
        }
    }
    public record ExportFileData(String relativePath, String entryName, long sizeBytes) {}

    public static final class BackupEntryLimitException extends IllegalArgumentException {
        private BackupEntryLimitException() {
            super("A Focus backup supports at most " + (MAX_BACKUP_ENTRIES - 1) + " attachments.");
        }
    }

    public record RestoreResult(int categories, int tasks, int progressUpdates, int attachments, boolean fullAccount) {
        public RestoreResult(int categories, int tasks, int progressUpdates, int attachments) {
            this(categories, tasks, progressUpdates, attachments, false);
        }
    }
    public interface Identified { Long id(); }
    public record BackupData(int version, Instant exportedAt, List<CategoryData> categories, List<TaskData> tasks,
                             List<ProgressData> progressUpdates, List<AttachmentData> attachments, List<LinkData> links,
                             List<ActivityData> activity, List<IterationData> iterations, List<TimeLogData> timeLogs,
                             List<DeletedTaskArchiveData> deletedTasks, List<TrashOperation> trashOperations,
                             WorkspaceSettingsData workspaceSettings, List<ExportFileData> exports) {}
    public record DeletedTaskSummary(Long id, String name, LocalDateTime deletedAt, String category, String status) {
        public String statusLabel() {
            return status.isEmpty() ? "" : TaskStatus.valueOf(status).getLabel();
        }
    }
    public record TrashOperation(String action, int count, LocalDateTime occurredAt) {}
    public record TrashMetrics(int deletedLast30Days, int restoredLast30Days, int permanentlyDeleted) {}
    public record DeletedTaskPreview(TaskData task, String category, String categoryColor, LocalDateTime deletedAt,
                                     LocalDateTime lastCompleted, RetainedIteration currentIteration,
                                     List<RetainedIteration> pastIterations) {}
    public record RetainedIteration(int iterationNumber, LocalDateTime completedAt, String completionNote, String taskNotes,
                                    List<DeletedEvent> timeline, Map<Integer, RetainedWorkSessions> workSessions) {}
    public record RetainedWorkSessions(List<TimeLogData> sessions, String total) {}
    public record DeletedEvent(LocalDateTime time, String title, String icon, String tone, String detail,
                               String notes, String reminder, TaskStatus status, Integer iteration,
                               List<AttachmentData> files, List<LinkData> links) {}
    public record TrashDownload(String name, InputStream stream) {}
    private record DeletedTask(TaskData task, CategoryData category, List<ProgressData> progress,
                               List<RetainedAttachment> attachments, List<LinkData> links, List<ActivityData> activity,
                               List<IterationData> iterations, List<TimeLogData> timeLogs) {
        private DeletedTask {
            progress = progress == null ? List.of() : progress;
            attachments = attachments == null ? List.of() : attachments;
            links = links == null ? List.of() : links;
            activity = activity == null ? List.of() : activity;
            iterations = iterations == null ? List.of() : iterations;
            timeLogs = timeLogs == null ? List.of() : timeLogs;
        }
    }
    private record RetainedAttachment(AttachmentData data, String storedName) {}
    public record IterationData(Long taskId, int number, LocalDateTime startedAt, LocalDateTime completedAt,
                                String completionNote, String taskNotes, LocalDateTime createdAt, LocalDateTime updatedAt,
                                LocalDate plannedDate, LocalDate deadline, Long id, Integer originalIterationNumber) {
        public IterationData(Long taskId, int number, LocalDateTime startedAt, LocalDateTime completedAt,
                             String completionNote, String taskNotes, LocalDateTime createdAt, LocalDateTime updatedAt) {
            this(taskId, number, startedAt, completedAt, completionNote, taskNotes, createdAt, updatedAt, null, null, null, null);
        }

        public static IterationData from(TaskIteration item) {
            return new IterationData(item.getTask().getId(), item.getIterationNumber(), item.getStartedAt(),
                    item.getCompletedAt(), item.getCompletionNote(), item.getTaskNotes(), item.getCreatedAt(), item.getUpdatedAt(),
                    item.getPlannedDate(), item.getDeadline(), item.getId(), item.getOriginalIterationNumber());
        }
    }
    public record TimeLogData(Long taskId, LocalDateTime startedAt, LocalDateTime endedAt, long durationSeconds,
                              String note, Map<LocalDate, Long> dailySeconds,
                              LocalDateTime createdAt, LocalDateTime updatedAt,
                              List<TimerInterval> timerIntervals, Long progressUpdateId, Integer iterationNumber) {
        public String getFormattedDuration() {
            return Task.formatSeconds(durationSeconds);
        }

        public static TimeLogData from(TaskTimeLog item) {
            return new TimeLogData(item.getTask().getId(), item.getStartedAt(), item.getEndedAt(), item.getDurationSeconds(),
                    item.getNote(), item.getDailySeconds(), item.getCreatedAt(), item.getUpdatedAt(), item.getTimerIntervals(), item.getProgressUpdateId(), item.getIterationNumber());
        }
    }
    public record ActivityData(Long taskId, String taskName, Long categoryId, String categoryName, String categoryColor,
                               TaskActivity.Action action, TaskStatus status, TaskStatus previousStatus,
                               LocalDateTime occurredAt, String note, Long progressUpdateId,
                               LocalDateTime boardEffectiveAt, LocalDate boardPlannedDate, LocalDate boardDeadline, String boardPriority) {
        public static ActivityData from(TaskActivity item) {
            return new ActivityData(item.getTaskId(), item.getTaskName(), item.getCategoryId(), item.getCategoryName(),
                    item.getCategoryColor(), item.getAction(), item.getStatus(), item.getPreviousStatus(),
                    item.getOccurredAt(), item.getNote(), item.getProgressUpdateId(),
                    item.getBoardEffectiveAt(), item.getBoardPlannedDate(), item.getBoardDeadline(), item.getBoardPriority());
        }
    }
    public record CategoryData(Long id, String name, String color, boolean archived, LocalDateTime createdAt, LocalDateTime updatedAt, String icon) implements Identified {}
    public record TaskData(Long id, Long categoryId, String name, String description, LocalDate plannedDate, LocalDate deadline,
                           TaskStatus status, Priority priority, LocalDateTime completedAt, String completionNote, Integer iteration, boolean archived,
                           LocalDateTime createdAt, LocalDateTime updatedAt, Integer boardPosition, long totalTimeSpentSeconds,
                           TaskTimerStatus timerStatus, LocalDateTime timerStartedAt, LocalDateTime timerSessionStartedAt,
                           long timerAccumulatedSeconds, Map<LocalDate, Long> timerDailySeconds,
                           List<TimerInterval> timerIntervals, Boolean starred, LocalDateTime starredAt,
                           String timerSessionNote, Long archivedFromTaskId, LocalDateTime archivedAt,
                           LocalDate boardPositionDate, Integer categoryBoardPosition, LocalDate categoryBoardPositionDate) implements Identified {}
    public record ProgressData(Long id, Long taskId, String description, String reminder, LocalDateTime recordedAt, Integer iteration,
                               LocalDateTime createdAt, LocalDateTime updatedAt) implements Identified {}
    public record AttachmentData(Long id, Long taskId, Long progressUpdateId, Integer iterationNumber, String originalName, String contentType,
                                 long sizeBytes, LocalDateTime createdAt, LocalDateTime updatedAt) implements Identified {
        public AttachmentData(Long id, Long taskId, Long progressUpdateId, String originalName, String contentType,
                              long sizeBytes, LocalDateTime createdAt, LocalDateTime updatedAt) {
            this(id, taskId, progressUpdateId, null, originalName, contentType, sizeBytes, createdAt, updatedAt);
        }
    }
    public record LinkData(Long id, Long taskId, String label, String url, LocalDateTime createdAt, LocalDateTime updatedAt, Long progressUpdateId, Integer iterationNumber) implements Identified {
        public LinkData(Long id, Long taskId, String label, String url, LocalDateTime createdAt, LocalDateTime updatedAt, Long progressUpdateId) {
            this(id, taskId, label, url, createdAt, updatedAt, progressUpdateId, null);
        }
    }
    private Path attachmentRoot() { return Workspace.directory(attachmentRoot); }
    private Path progressRoot() { return Workspace.directory(progressRoot); }
}
