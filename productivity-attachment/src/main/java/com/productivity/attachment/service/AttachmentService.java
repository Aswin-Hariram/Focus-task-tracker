package com.productivity.attachment.service;

import com.productivity.core.security.Workspace;
import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.core.common.AppConstants;
import com.productivity.core.common.UploadLimitProvider;
import com.productivity.core.exception.ResourceNotFoundException;
import com.productivity.framework.security.SecurityUtils;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
@EnableScheduling
@Transactional(readOnly = true)
public class AttachmentService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AttachmentService.class);

    private static final String PENDING_DELETE_DIRECTORY = ".pending-attachment-deletions";
    private final java.util.Set<Path> pendingDeletes = java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate cleanupJdbc;

    @Autowired(required = false)
    private org.springframework.transaction.support.TransactionTemplate cleanupTransactions;

    private final AttachmentRepository attachments;
    private final ReferenceLinkRepository links;
    private final Path taskStorageRoot;
    private final Path progressStorageRoot;
    private final Path exportsStorageRoot;
    private final UploadLimitProvider uploadLimitProvider;

    public AttachmentService(AttachmentRepository attachments, ReferenceLinkRepository links,
                             @Value("${app.storage.root:./storage}") String storageRoot) {
        this(attachments, links, storageRoot, null);
    }

    @Autowired
    public AttachmentService(AttachmentRepository attachments, ReferenceLinkRepository links,
                             @Value("${app.storage.root:./storage}") String storageRoot,
                             @Autowired(required = false) UploadLimitProvider uploadLimitProvider) {
        this.attachments = attachments;
        this.links = links;
        this.uploadLimitProvider = uploadLimitProvider;
        Path base = Path.of(storageRoot).toAbsolutePath().normalize();
        this.taskStorageRoot = base.resolve(AppConstants.TASK_ATTACHMENTS_DIR);
        this.progressStorageRoot = base.resolve(AppConstants.PROGRESS_ATTACHMENTS_DIR);
        this.exportsStorageRoot = base.resolve(AppConstants.EXPORTS_DIR);
        initDirectories();
    }

    private void initDirectories() {
        try {
            Files.createDirectories(taskStorageRoot());
            Files.createDirectories(progressStorageRoot());
            Files.createDirectories(exportsStorageRoot());
        } catch (IOException ignored) {}
    }

    public List<Attachment> filesForTask(Long taskId) { return attachments.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId); }
    public List<Attachment> allFilesForTask(Long taskId) { return attachments.findByTaskIdOrderByCreatedAtDesc(taskId); }
    public List<Attachment> filesForProgress(Long progressUpdateId) { return attachments.findByProgressUpdateIdOrderByCreatedAtDesc(progressUpdateId); }
    public List<ReferenceLink> linksForTask(Long taskId) { return links.findByTaskIdAndProgressUpdateIdIsNullOrderByCreatedAtDesc(taskId); }
    public List<ReferenceLink> findAllLinksForTask(Long taskId) { return links.findByTaskIdOrderByCreatedAtDesc(taskId); }
    public List<ReferenceLink> linksForProgress(Long progressUpdateId) { return links.findByProgressUpdateIdOrderByCreatedAtDesc(progressUpdateId); }
    public Attachment get(Long id) { return attachments.findById(id).orElseThrow(() -> new ResourceNotFoundException("Attachment not found")); }
    public ReferenceLink getLink(Long id) { return links.findById(id).orElseThrow(() -> new ResourceNotFoundException("Reference link not found")); }

    public long maxUploadBytes() {
        if (uploadLimitProvider == null) {
            return AppConstants.MAX_ATTACHMENT_BYTES;
        }
        long limit = uploadLimitProvider.maxUploadBytes();
        return limit > 0 ? limit : AppConstants.MAX_ATTACHMENT_BYTES;
    }

    @Transactional(readOnly = true, noRollbackFor = IllegalArgumentException.class)
    public void validateUploadSize(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return;
        }
        long maxBytes = maxUploadBytes();
        if (maxBytes > 0 && file.getSize() > maxBytes) {
            String original = SecurityUtils.sanitizeFilename(file.getOriginalFilename());
            throw new IllegalArgumentException("File \"" + original + "\" exceeds the "
                    + UploadLimitProvider.formatBytes(maxBytes) + " upload limit.");
        }
    }

    @Transactional(readOnly = true, noRollbackFor = IllegalArgumentException.class)
    public void validateUploadSizes(Collection<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        for (MultipartFile file : files) {
            validateUploadSize(file);
        }
    }

    @Transactional
    public Attachment store(Long taskId, MultipartFile file) throws IOException {
        return store(taskId, null, null, file);
    }

    @Transactional
    public Attachment storeTaskAttachment(Long taskId, Integer iterationNumber, MultipartFile file) throws IOException {
        return store(taskId, null, iterationNumber, file);
    }

    @Transactional
    public Attachment storeCompletionAttachment(Long taskId, MultipartFile file) throws IOException {
        return store(taskId, null, null, file);
    }

    @Transactional
    public Attachment storeCompletionAttachment(Long taskId, Integer iterationNumber, MultipartFile file) throws IOException {
        return store(taskId, null, iterationNumber, file);
    }

    @Transactional
    public Attachment storeProgressAttachment(Long taskId, Long progressUpdateId, MultipartFile file) throws IOException {
        return store(taskId, progressUpdateId, null, file);
    }

    @Transactional
    public Attachment store(Long taskId, Long progressUpdateId, MultipartFile file) throws IOException {
        return store(taskId, progressUpdateId, null, file);
    }

    @Transactional
    public Attachment store(Long taskId, Long progressUpdateId, Integer iterationNumber, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Choose a file to upload");
        validateUploadSize(file);
        String contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
        String suppliedType = file.getContentType();
        if (suppliedType != null && !suppliedType.isBlank()) {
            try {
                MediaType parsed = MediaType.parseMediaType(suppliedType);
                if (parsed.isConcrete()) contentType = parsed.getType() + "/" + parsed.getSubtype();
            } catch (InvalidMediaTypeException ignored) {
                // The original file can still be downloaded as binary data.
            }
        }
        if (contentType.length() > 120) contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
        String original = SecurityUtils.sanitizeFilename(file.getOriginalFilename());
        if (original.length() > 255) {
            int dot = original.lastIndexOf('.');
            if (dot > 0 && original.length() - dot <= 32) {
                String ext = original.substring(dot);
                original = original.substring(0, 255 - ext.length()) + ext;
            } else {
                original = original.substring(0, 255);
            }
        }

        Path targetDir = progressUpdateId != null ? progressStorageRoot() : taskStorageRoot();
        Files.createDirectories(targetDir);

        String extension = original.contains(".") ? original.substring(original.lastIndexOf('.')).toLowerCase(java.util.Locale.ROOT) : "";
        if (extension.length() > 32) {
            extension = extension.substring(0, 32);
        }
        String stored = UUID.randomUUID() + extension;
        Path targetPath = SecurityUtils.validatePathWithinRoot(targetDir.resolve(stored), targetDir);
        boolean transactional = TransactionSynchronizationManager.isSynchronizationActive();
        if (transactional) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) removeStoredFile(targetPath);
                }
            });
        }
        try {
            file.transferTo(targetPath);
        } catch (IOException | RuntimeException ex) {
            removeStoredFile(targetPath);
            throw ex;
        }

        Attachment attachment = new Attachment();
        attachment.setTaskId(taskId);
        attachment.setProgressUpdateId(progressUpdateId);
        attachment.setIterationNumber(iterationNumber);
        attachment.setOriginalName(original);
        attachment.setStoredName(stored);
        attachment.setContentType(contentType);
        attachment.setSizeBytes(file.getSize());
        return attachments.save(attachment);
    }

    @Transactional
    public void reconcileMissingFiles(Long taskId) {
        Path taskRoot = taskStorageRoot();
        Path progressRoot = progressStorageRoot();
        if (!Files.isDirectory(taskRoot.getParent())) return;
        if (!Files.isDirectory(taskRoot) && !Files.isDirectory(progressRoot)) return;

        List<Attachment> candidates = taskId == null ? attachments.findAll() : allFilesForTask(taskId);
        List<Long> missingIds = candidates.stream()
                .filter(attachment -> isMissing(taskRoot, attachment) && isMissing(progressRoot, attachment))
                .map(Attachment::getId)
                .toList();
        if (!missingIds.isEmpty()) attachments.deleteAllByIdInBatch(missingIds);
    }

    private boolean isMissing(Path root, Attachment attachment) {
        Path file = SecurityUtils.validatePathWithinRoot(root.resolve(attachment.getStoredName()), root);
        return Files.notExists(file, LinkOption.NOFOLLOW_LINKS);
    }

    public Resource load(Attachment attachment) throws IOException {
        Path taskPath = SecurityUtils.validatePathWithinRoot(taskStorageRoot().resolve(attachment.getStoredName()), taskStorageRoot());
        Path progressPath = SecurityUtils.validatePathWithinRoot(progressStorageRoot().resolve(attachment.getStoredName()), progressStorageRoot());

        Path resolved = null;
        if (Files.isRegularFile(taskPath)) {
            resolved = taskPath;
        } else if (Files.isRegularFile(progressPath)) {
            resolved = progressPath;
        }

        if (resolved == null) {
            throw new ResourceNotFoundException("Attachment file not found");
        }
        return new UrlResource(resolved.toUri());
    }

    @Transactional
    public Attachment renameFile(Long taskId, Long id, String newName) {
        if (newName == null || newName.isBlank()) {
            throw new IllegalArgumentException("File name cannot be blank");
        }
        if (taskId == null) {
            throw new IllegalArgumentException("Attachment does not belong to this task");
        }
        Attachment attachment = get(id);
        if (!taskId.equals(attachment.getTaskId())) {
            throw new IllegalArgumentException("Attachment does not belong to this task");
        }
        String sanitized = SecurityUtils.sanitizeFilename(newName);
        String existing = attachment.getOriginalName();
        int dot = existing != null ? existing.lastIndexOf('.') : -1;
        String ext = dot > 0 && existing.length() - dot <= 32 ? existing.substring(dot) : "";
        if (!ext.isEmpty() && !sanitized.toLowerCase(java.util.Locale.ROOT).endsWith(ext.toLowerCase(java.util.Locale.ROOT))) {
            int maxBase = Math.max(1, 255 - ext.length());
            if (sanitized.length() > maxBase) {
                sanitized = sanitized.substring(0, maxBase);
            }
            sanitized = sanitized + ext;
        } else if (sanitized.length() > 255) {
            sanitized = sanitized.substring(0, 255);
        }
        attachment.setOriginalName(sanitized);
        return attachments.save(attachment);
    }

    @Transactional
    public void deleteFile(Long taskId, Long id) throws IOException {
        Attachment attachment = get(id);
        if (!attachment.getTaskId().equals(taskId)) throw new IllegalArgumentException("Attachment does not belong to this task");
        Path taskPath = SecurityUtils.validatePathWithinRoot(taskStorageRoot().resolve(attachment.getStoredName()), taskStorageRoot());
        Path progressPath = SecurityUtils.validatePathWithinRoot(progressStorageRoot().resolve(attachment.getStoredName()), progressStorageRoot());
        attachments.delete(attachment);
        removeAfterCommit(List.of(taskPath, progressPath));
    }

    @Transactional
    public void deleteAllForTask(Long taskId) throws IOException {
        List<Attachment> taskFiles = allFilesForTask(taskId);
        List<Path> paths = new java.util.ArrayList<>();
        for (Attachment att : taskFiles) {
            paths.add(SecurityUtils.validatePathWithinRoot(taskStorageRoot().resolve(att.getStoredName()), taskStorageRoot()));
            paths.add(SecurityUtils.validatePathWithinRoot(progressStorageRoot().resolve(att.getStoredName()), progressStorageRoot()));
            attachments.delete(att);
        }
        removeAfterCommit(paths);
        List<ReferenceLink> taskLinks = links.findByTaskIdOrderByCreatedAtDesc(taskId);
        links.deleteAll(taskLinks);
    }

    @Transactional
    public void moveProgressResourcesToTask(Long progressUpdateId) {
        moveProgressResourcesToTask(progressUpdateId, null);
    }

    @Transactional
    public void moveProgressResourcesToTask(Long progressUpdateId, Integer iterationNumber) {
        filesForProgress(progressUpdateId).forEach(file -> {
            file.setProgressUpdateId(null);
            if (iterationNumber != null) {
                file.setIterationNumber(iterationNumber);
            }
        });
        linksForProgress(progressUpdateId).forEach(link -> {
            link.setProgressUpdateId(null);
            if (iterationNumber != null) {
                link.setIterationNumber(iterationNumber);
            }
        });
        attachments.flush();
        links.flush();
    }

    @Transactional
    public void deleteAllForProgress(Long progressUpdateId) {
        List<Attachment> progressFiles = filesForProgress(progressUpdateId);
        List<Path> paths = new java.util.ArrayList<>();
        for (Attachment file : progressFiles) {
            paths.add(SecurityUtils.validatePathWithinRoot(taskStorageRoot().resolve(file.getStoredName()), taskStorageRoot()));
            paths.add(SecurityUtils.validatePathWithinRoot(progressStorageRoot().resolve(file.getStoredName()), progressStorageRoot()));
        }
        attachments.deleteAll(progressFiles);
        links.deleteAll(linksForProgress(progressUpdateId));
        removeAfterCommit(paths);
    }

    private void removeAfterCommit(List<Path> paths) {
        if (paths.isEmpty()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            paths.forEach(this::removeStoredFile);
            return;
        }
        if (cleanupJdbc != null) {
            Path taskRoot = taskStorageRoot();
            Path progressRoot = progressStorageRoot();
            for (Path path : paths) {
                if (path.getParent().equals(taskRoot) || path.getParent().equals(progressRoot)) {
                    cleanupJdbc.update("insert into attachment_cleanup_jobs (storage_kind, stored_name) values (?, ?)",
                            path.getParent().equals(taskRoot) ? "task" : "progress", path.getFileName().toString());
                }
            }
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                paths.forEach(AttachmentService.this::removeStoredFile);
            }
        });
    }

    private synchronized void removeStoredFile(Path path) {
        Path queue = path.getParent().resolve(PENDING_DELETE_DIRECTORY);
        Path marker = queue.resolve(path.getFileName());
        try {
            Files.deleteIfExists(path);
            if (Files.isDirectory(queue, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(marker);
            pendingDeletes.remove(path);
        } catch (IOException ex) {
            if (pendingDeletes.add(path)) {
                LOG.warn("Could not remove attachment file {}; deletion will be retried", path, ex);
            }
            try {
                Files.createDirectories(queue);
                if (Files.isDirectory(queue, LinkOption.NOFOLLOW_LINKS)
                        && !Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) Files.createFile(marker);
            } catch (IOException markerFailure) {
                LOG.debug("Could not persist pending attachment deletion for {}", path, markerFailure);
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.storage.attachment-cleanup-delay-ms:60000}", initialDelay = 5000)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void retryPendingAttachmentDeletes() {
        List.copyOf(pendingDeletes).forEach(this::removeStoredFile);
        drainCleanupJobs(null);
        retryPendingDeletesIn(taskStorageRoot);
        retryPendingDeletesIn(progressStorageRoot);
        Path workspaces = taskStorageRoot.getParent().resolve("workspaces");
        if (!Files.isDirectory(workspaces, LinkOption.NOFOLLOW_LINKS)) return;
        try (var accounts = Files.newDirectoryStream(workspaces)) {
            for (Path account : accounts) {
                if (!Files.isDirectory(account, LinkOption.NOFOLLOW_LINKS)) continue;
                try {
                    if (!UUID.fromString(account.getFileName().toString()).toString().equals(account.getFileName().toString())) continue;
                } catch (IllegalArgumentException ex) {
                    continue;
                }
                drainCleanupJobs(UUID.fromString(account.getFileName().toString()));
                retryPendingDeletesIn(account.resolve(taskStorageRoot.getFileName()));
                retryPendingDeletesIn(account.resolve(progressStorageRoot.getFileName()));
            }
        } catch (IOException ex) {
            LOG.warn("Could not scan workspace attachment cleanup markers", ex);
        }
    }

    private record CleanupJob(long id, String kind, String storedName) {}

    private void drainCleanupJobs(UUID workspace) {
        if (cleanupJdbc == null || cleanupTransactions == null) return;
        UUID previous = Workspace.current();
        if (workspace == null) Workspace.leave();
        else Workspace.enter(workspace);
        try {
            var jobs = cleanupTransactions.execute(transaction -> cleanupJdbc.query(
                    "select id, storage_kind, stored_name from attachment_cleanup_jobs order by id limit 200",
                    (row, index) -> new CleanupJob(row.getLong(1), row.getString(2), row.getString(3))));
            if (jobs == null) return;
            for (CleanupJob job : jobs) {
                Path root = "task".equals(job.kind()) ? taskStorageRoot() : progressStorageRoot();
                Path name = Path.of(job.storedName());
                if (!name.equals(name.getFileName()) || name.toString().equals(".") || name.toString().equals("..")) {
                    LOG.warn("Skipping invalid attachment cleanup job {}", job.id());
                    continue;
                }
                Path file = root.resolve(name);
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                removeStoredFile(file);
                if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                    cleanupTransactions.executeWithoutResult(transaction -> cleanupJdbc.update(
                            "delete from attachment_cleanup_jobs where id = ?", job.id()));
                }
            }
        } catch (org.springframework.dao.DataAccessException ex) {
            LOG.debug("Could not process pending attachment cleanup jobs", ex);
        } finally {
            if (previous == null) Workspace.leave();
            else Workspace.enter(previous);
        }
    }

    private void retryPendingDeletesIn(Path root) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return;
        Path queue = root.resolve(PENDING_DELETE_DIRECTORY);
        if (!Files.isDirectory(queue, LinkOption.NOFOLLOW_LINKS)) return;
        try (var markers = Files.newDirectoryStream(queue)) {
            for (Path marker : markers) {
                if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) continue;
                Path file = root.resolve(marker.getFileName());
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                removeStoredFile(file);
            }
        } catch (IOException ex) {
            LOG.warn("Could not scan attachment cleanup markers in {}", root, ex);
        }
    }

    public Path saveExportFile(String filename, byte[] content) throws IOException {
        Files.createDirectories(exportsStorageRoot());
        String safeName = SecurityUtils.sanitizeFilename(filename);
        Path target = SecurityUtils.validatePathWithinRoot(exportsStorageRoot().resolve(safeName), exportsStorageRoot());
        Files.write(target, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        return target;
    }

    @Transactional
    public ReferenceLink addLink(Long taskId, String label, String url) {
        return addProgressLink(taskId, null, null, label, url);
    }

    @Transactional
    public ReferenceLink addLink(Long taskId, Integer iterationNumber, String label, String url) {
        return addProgressLink(taskId, null, iterationNumber, label, url);
    }

    @Transactional
    public ReferenceLink addProgressLink(Long taskId, Long progressUpdateId, String label, String url) {
        return addProgressLink(taskId, progressUpdateId, null, label, url);
    }

    @Transactional
    public ReferenceLink addProgressLink(Long taskId, Long progressUpdateId, Integer iterationNumber, String label, String url) {
        ReferenceLink link = validatedLink(label, url);
        link.setTaskId(taskId);
        link.setProgressUpdateId(progressUpdateId);
        link.setIterationNumber(iterationNumber);
        return links.save(link);
    }

    @Transactional
    public ReferenceLink editLink(Long taskId, Long linkId, String label, String url) {
        ReferenceLink link = getLink(linkId);
        if (taskId == null || !taskId.equals(link.getTaskId()) || link.getProgressUpdateId() != null) {
            throw new IllegalArgumentException("Reference link does not belong to this task");
        }
        ReferenceLink values = validatedLink(label, url);
        link.setLabel(values.getLabel());
        link.setUrl(values.getUrl());
        return links.save(link);
    }

    @Transactional
    public void editProgressLink(Long taskId, Long progressId, Long linkId, String label, String url) {
        ReferenceLink link = getLink(linkId);
        if (taskId == null || progressId == null || !taskId.equals(link.getTaskId()) || !progressId.equals(link.getProgressUpdateId())) {
            throw new IllegalArgumentException("Reference link does not belong to this progress update");
        }
        ReferenceLink values = validatedLink(label, url);
        link.setLabel(values.getLabel());
        link.setUrl(values.getUrl());
    }

    @Transactional(readOnly = true, noRollbackFor = IllegalArgumentException.class)
    public void validateLink(String label, String url) {
        validatedLink(label, url);
    }

    private ReferenceLink validatedLink(String label, String url) {
        URI uri;
        try { uri = URI.create(url == null ? "" : url.trim()); } catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Enter a valid URL"); }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null) {
            throw new IllegalArgumentException("URL must start with http:// or https://");
        }
        String normalizedLabel = label == null || label.isBlank() ? uri.getHost() : label.trim();
        if (normalizedLabel.length() > 120) throw new IllegalArgumentException("Link label must be 120 characters or fewer");
        if (uri.toString().length() > 1000) throw new IllegalArgumentException("URL must be 1,000 characters or fewer");
        ReferenceLink link = new ReferenceLink();
        link.setLabel(normalizedLabel);
        link.setUrl(uri.toString());
        return link;
    }

    @Transactional
    public void deleteLink(Long taskId, Long id) {
        ReferenceLink link = getLink(id);
        if (!link.getTaskId().equals(taskId)) throw new IllegalArgumentException("Reference link does not belong to this task");
        links.delete(link);
    }
    private Path taskStorageRoot() { return Workspace.directory(taskStorageRoot); }
    private Path progressStorageRoot() { return Workspace.directory(progressStorageRoot); }
    private Path exportsStorageRoot() { return Workspace.directory(exportsStorageRoot); }
}
