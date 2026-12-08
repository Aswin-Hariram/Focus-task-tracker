package com.productivity.task.service;

import com.productivity.core.security.Workspace;
import com.productivity.core.common.AppConstants;
import com.productivity.framework.security.SecurityUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TrashFileCleanup {
    private static final Logger LOG = LoggerFactory.getLogger(TrashFileCleanup.class);
    private final JdbcTemplate jdbc;
    private final Path taskRoot;
    private final Path progressRoot;

    public TrashFileCleanup(JdbcTemplate jdbc, @Value("${app.storage.root:./storage}") String storageRoot) {
        this.jdbc = jdbc;
        Path root = Path.of(storageRoot).toAbsolutePath().normalize();
        taskRoot = root.resolve(AppConstants.TASK_ATTACHMENTS_DIR);
        progressRoot = root.resolve(AppConstants.PROGRESS_ATTACHMENTS_DIR);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Set<Path> paths) {
        for (Path path : paths) {
            jdbc.update("insert into trash_file_cleanup (stored_name, progress_file) values (?, ?)",
                    path.getFileName().toString(), progressRoot().equals(path.getParent()));
        }
    }

    public int pending() {
        return jdbc.queryForObject("select count(*) from trash_file_cleanup", Integer.class);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int retry() {
        jdbc.queryForList("select id from workspace_settings where id = 1 for update", Integer.class);
        var files = jdbc.query("select stored_name, progress_file from trash_file_cleanup",
                (row, index) -> new PendingFile(row.getString("stored_name"), row.getBoolean("progress_file")));
        int remaining = 0;
        for (PendingFile file : files) {
            Path root = file.progress() ? progressRoot() : taskRoot();
            try {
                Path path = SecurityUtils.validatePathWithinRoot(root.resolve(file.name()), root);
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("A directory occupies the attachment path.");
                }
                Files.deleteIfExists(path);
                jdbc.update("delete from trash_file_cleanup where stored_name = ? and progress_file = ?",
                        file.name(), file.progress());
            } catch (IOException | IllegalArgumentException | SecurityException ex) {
                remaining++;
                LOG.warn("Trash attachment cleanup could not remove {}", file.name(), ex);
            }
        }
        return remaining;
    }

    private record PendingFile(String name, boolean progress) {}
    private Path taskRoot() { return Workspace.directory(taskRoot); }
    private Path progressRoot() { return Workspace.directory(progressRoot); }
}
