package com.productivity.settingsbackup.service;

import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class FocusStorageTest {
    @Test
    void upgradesExistingAccountLocationAndPreservesSubsequentChoice(@TempDir Path directory) throws Exception {
        var account = java.util.UUID.randomUUID();
        var documents = directory.resolve("Documents");
        var storage = new FocusStorage(directory.toString(), documents.toString(), mock(TaskRepository.class),
                mock(ProgressUpdateRepository.class), mock(TaskActivityRepository.class),
                mock(AttachmentService.class), mock(ReferenceLinkRepository.class));
        com.productivity.core.security.Workspace.enter(account);
        try {
            Path state = directory.resolve("workspaces").resolve(account.toString()).resolve("focus-location");
            Path legacy = Files.createDirectories(state.resolve("files"));
            Files.writeString(state.resolve("location.txt"), legacy.toRealPath().toString());
            storage.syncAll();
            assertThat(storage.location()).isEqualTo(documents.toRealPath());
            assertThat(documents.resolve("focus/Users/User [" + account + "]")).isDirectory();
            Path custom = Files.createDirectory(directory.resolve("Custom"));
            storage.select(custom);
            storage.syncAll();
            assertThat(storage.location()).isEqualTo(custom.toRealPath());
        } finally {
            com.productivity.core.security.Workspace.leave();
        }
    }

    @Test
    void createsDefaultFolderOnFirstSyncAndRemembersCustomSelection(@TempDir Path directory) throws Exception {
        Path documents = directory.resolve("Documents");
        Path state = directory.resolve("storage");
        var tasks = mock(TaskRepository.class);
        var updates = mock(ProgressUpdateRepository.class);
        var activity = mock(TaskActivityRepository.class);
        var attachments = mock(AttachmentService.class);
        var links = mock(ReferenceLinkRepository.class);
        var storage = new FocusStorage(state.toString(), documents.toString(), tasks, updates, activity, attachments, links);

        assertThat(storage.location()).isEqualTo(documents);
        storage.syncAll();
        assertThat(documents.resolve("focus")).isDirectory();

        Path custom = Files.createDirectory(directory.resolve("Custom"));
        storage.select(custom);
        var reopened = new FocusStorage(state.toString(), documents.toString(), tasks, updates, activity, attachments, links);
        assertThat(reopened.location()).isEqualTo(custom.toRealPath());
        assertThat(custom.resolve("focus")).isDirectory();
    }

    @Test
    void syncsTaskWithProgressFolderAttachmentsLinksAndCompleteMessageHistory(@TempDir Path directory) throws Exception {
        Path documents = directory.resolve("Documents");
        Path state = directory.resolve("storage");
        var tasks = mock(TaskRepository.class);
        var updates = mock(ProgressUpdateRepository.class);
        var activity = mock(TaskActivityRepository.class);
        var attachments = mock(AttachmentService.class);
        var links = mock(ReferenceLinkRepository.class);

        var task = new com.productivity.task.entity.Task();
        task.setId(42L);
        task.setName("Design Architecture");
        task.setDescription("Initial system design draft");
        task.restoreAuditTimestamps(java.time.LocalDateTime.of(2026, 11, 23, 10, 0, 0), null);
        task.setCompletedAt(java.time.LocalDateTime.of(2026, 11, 23, 18, 0, 0));
        task.setCompletionNote("All deliverables met and reviewed.");

        var update = new com.productivity.progress.entity.ProgressUpdate();
        update.setId(101L);
        update.setTask(task);
        update.setDescription("Backend module structure finalized");
        update.setRecordedAt(java.time.LocalDateTime.of(2026, 11, 23, 14, 30, 0));
        update.setReminder("Check database pooling configuration");

        var link = new com.productivity.attachment.entity.ReferenceLink();
        link.setId(201L);
        link.setTaskId(42L);
        link.setLabel("Architecture Diagram");
        link.setUrl("https://wiki.example.com/arch");
        link.setProgressUpdateId(101L);

        org.mockito.Mockito.when(tasks.findById(42L)).thenReturn(java.util.Optional.of(task));
        org.mockito.Mockito.when(tasks.findAll()).thenReturn(java.util.List.of(task));
        org.mockito.Mockito.when(updates.findByTaskIdOrderByRecordedAtDesc(42L)).thenReturn(java.util.List.of(update));
        org.mockito.Mockito.when(links.findByTaskIdOrderByCreatedAtDesc(42L)).thenReturn(java.util.List.of(link));
        org.mockito.Mockito.when(attachments.allFilesForTask(42L)).thenReturn(java.util.List.of());
        org.mockito.Mockito.when(activity.findByTaskIdOrderByOccurredAtDescIdDesc(42L)).thenReturn(java.util.List.of());

        var storage = new FocusStorage(state.toString(), documents.toString(), tasks, updates, activity, attachments, links);
        storage.sync(42L);

        Path focusFolder = documents.resolve("focus");
        assertThat(focusFolder).isDirectory();

        Path taskFolder = focusFolder.resolve("Design Architecture [42]");
        assertThat(taskFolder).isDirectory();

        // Check Progress update folder with timestamp
        Path updateFolder = taskFolder.resolve("Progress update - 2026-11-23_14-30-00 [101]");
        assertThat(updateFolder).isDirectory();

        // Check links.txt inside progress update folder
        Path linkFile = updateFolder.resolve("links.txt");
        assertThat(linkFile).isRegularFile();
        assertThat(Files.readString(linkFile)).contains("Architecture Diagram", "https://wiki.example.com/arch");

        // Check message.txt inside progress update folder containing progress update and message log from creation to end
        Path messageFile = updateFolder.resolve("message.txt");
        assertThat(messageFile).isRegularFile();
        String messageContent = Files.readString(messageFile);
        assertThat(messageContent).contains("Backend module structure finalized", "Task created", "Initial system design draft", "Task completed", "All deliverables met and reviewed.");

        // Check timeline.txt inside progress update folder
        Path timelineFile = updateFolder.resolve("timeline.txt");
        assertThat(timelineFile).isRegularFile();
        assertThat(Files.readString(timelineFile)).contains("Task created", "Task completed");

        Files.move(focusFolder, documents.resolve("old-focus"));
        storage.sync(42L);
        assertThat(linkFile).isRegularFile();
        assertThat(Files.readString(linkFile)).contains("https://wiki.example.com/arch");
        assertThat(timelineFile).isRegularFile();
        org.mockito.Mockito.verify(links, org.mockito.Mockito.never()).delete(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void keepsAnUnavailableCustomLocationUntilItReturns(@TempDir Path directory) throws Exception {
        Path custom = Files.createDirectory(directory.resolve("Custom")).toRealPath();
        Path offline = directory.resolve("Offline");
        var storage = new FocusStorage(directory.resolve("storage").toString(), directory.resolve("Documents").toString(),
                mock(TaskRepository.class), mock(ProgressUpdateRepository.class), mock(TaskActivityRepository.class),
                mock(AttachmentService.class), mock(ReferenceLinkRepository.class));
        storage.select(custom);
        Files.move(custom, offline);

        assertThatThrownBy(storage::syncAll).isInstanceOf(java.io.IOException.class).hasMessageContaining(custom.toString());
        assertThat(storage.location()).isEqualTo(custom);
        assertThat(custom).doesNotExist();

        Files.move(offline, custom);
        storage.syncAll();
        assertThat(storage.workspaceFolder(custom)).isDirectory();
    }

    @Test
    void migratesOnlyTheLegacyServiceDefaultAndPreservesConflictingFiles(@TempDir Path directory) throws Exception {
        Path legacy = Files.createDirectories(directory.resolve("LocalService/Documents"));
        Path documents = Files.createDirectory(directory.resolve("Documents"));
        Path custom = Files.createDirectory(directory.resolve("Custom"));
        String state = directory.resolve("storage").toString();
        var tasks = mock(TaskRepository.class);
        var progress = mock(ProgressUpdateRepository.class);
        var activity = mock(TaskActivityRepository.class);
        var attachments = mock(AttachmentService.class);
        var links = mock(ReferenceLinkRepository.class);
        var previous = new FocusStorage(state, legacy.toString(), tasks, progress, activity, attachments, links);
        previous.syncAll();
        Path source = previous.workspaceFolder(legacy).resolve("report.csv");
        Files.writeString(source, "older export");
        Path destination = Files.createDirectories(documents.resolve("focus")).resolve(source.getFileName());
        Files.writeString(destination, "different export");

        var current = new FocusStorage(state, documents.toString(), tasks, progress, activity, attachments, links, legacy.toRealPath());
        assertThatThrownBy(current::moveLegacyDefault).isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("A different file already exists");
        assertThat(current.location()).isEqualTo(legacy.toRealPath());
        assertThat(Files.readString(source)).isEqualTo("older export");
        assertThat(Files.readString(destination)).isEqualTo("different export");

        Files.delete(destination);
        current.syncAll();
        assertThat(current.location()).isEqualTo(documents.toRealPath());
        assertThat(Files.readString(destination)).isEqualTo("older export");
        assertThat(source).doesNotExist();

        current.select(custom);
        assertThat(current.moveLegacyDefault()).isFalse();
        assertThat(current.location()).isEqualTo(custom.toRealPath());
    }

    @Test
    void changingLocationMovesExistingFilesAndResetToDefaultRestoresOriginal(@TempDir Path directory) throws Exception {
        var account = java.util.UUID.randomUUID();
        Path defaultDocs = Files.createDirectory(directory.resolve("Documents"));
        Path newLocation = Files.createDirectory(directory.resolve("NewDrive"));
        Path state = directory.resolve("storage");
        var storage = new FocusStorage(state.toString(), defaultDocs.toString(), mock(TaskRepository.class),
                mock(ProgressUpdateRepository.class), mock(TaskActivityRepository.class),
                mock(AttachmentService.class), mock(ReferenceLinkRepository.class));
        com.productivity.core.security.Workspace.enter(account);
        try {
            storage.syncAll();
            Path oldRoot = storage.workspaceFolder(storage.location());
            Path exportFile = oldRoot.resolve("Exports/Tasks/report.csv");
            Files.writeString(exportFile, "id,name\n1,Sample");
            Path trashFile = oldRoot.resolve("Trash/deleted-note.txt");
            Files.writeString(trashFile, "trashed content");

            // Resolve full workspace folder path (as edited in UI) back to its base location
            Path fullTarget = newLocation.resolve(storage.workspaceFolderSuffix());
            Path resolved = storage.resolveBaseLocation(fullTarget);
            assertThat(resolved).isEqualTo(newLocation);

            storage.select(resolved);
            assertThat(storage.location()).isEqualTo(newLocation.toRealPath());

            Path newRoot = storage.workspaceFolder(storage.location());
            assertThat(newRoot.resolve("Exports/Tasks/report.csv")).isRegularFile();
            assertThat(Files.readString(newRoot.resolve("Exports/Tasks/report.csv"))).isEqualTo("id,name\n1,Sample");
            assertThat(newRoot.resolve("Trash/deleted-note.txt")).isRegularFile();
            assertThat(Files.exists(exportFile)).isFalse();
            assertThat(Files.exists(trashFile)).isFalse();

            // Reset to default moves files back to defaultDocs
            storage.resetToDefault();
            assertThat(storage.location()).isEqualTo(defaultDocs.toRealPath());
            Path restoredRoot = storage.workspaceFolder(storage.location());
            assertThat(restoredRoot.resolve("Exports/Tasks/report.csv")).isRegularFile();
            assertThat(Files.exists(newRoot.resolve("Exports/Tasks/report.csv"))).isFalse();
        } finally {
            com.productivity.core.security.Workspace.leave();
        }
    }

    @Test
    void writesReadmeIndexHtmlAndStageRememberAttachment(@TempDir Path directory) throws Exception {
        var account = java.util.UUID.randomUUID();
        Path documents = Files.createDirectory(directory.resolve("Documents"));
        Path state = directory.resolve("storage");
        var tasks = mock(TaskRepository.class);
        var updates = mock(ProgressUpdateRepository.class);
        var activity = mock(TaskActivityRepository.class);
        var attachments = mock(AttachmentService.class);
        var links = mock(ReferenceLinkRepository.class);
        var sessions = mock(com.productivity.task.repository.TaskTimeLogRepository.class);

        var task = new com.productivity.task.entity.Task();
        task.setId(7L);
        task.setName("Prepare Quarterly Report");
        task.setDescription("Gather Q4 metrics");
        task.restoreAuditTimestamps(java.time.LocalDateTime.of(2026, 12, 1, 9, 0, 0), null);

        org.mockito.Mockito.when(tasks.findById(7L)).thenReturn(java.util.Optional.of(task));
        org.mockito.Mockito.when(tasks.findAll()).thenReturn(java.util.List.of(task));
        org.mockito.Mockito.when(updates.findByTaskIdOrderByRecordedAtDesc(7L)).thenReturn(java.util.List.of());
        org.mockito.Mockito.when(links.findByTaskIdOrderByCreatedAtDesc(7L)).thenReturn(java.util.List.of());
        org.mockito.Mockito.when(attachments.allFilesForTask(7L)).thenReturn(java.util.List.of());
        org.mockito.Mockito.when(activity.findByTaskIdOrderByOccurredAtDescIdDesc(7L)).thenReturn(java.util.List.of());
        org.mockito.Mockito.when(sessions.findByTaskIdOrderByStartedAtDesc(7L)).thenReturn(java.util.List.of());

        var storage = new FocusStorage(state.toString(), documents.toString(), tasks, updates, activity, attachments, links);
        var sessionsField = FocusStorage.class.getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        sessionsField.set(storage, sessions);

        com.productivity.core.security.Workspace.enter(account);
        try {
            storage.sync(7L);
            Path root = storage.workspaceFolder(storage.location());
            assertThat(root.resolve("README.txt")).isRegularFile();
            assertThat(Files.readString(root.resolve("README.txt"))).contains("Folder Structure", "Tasks/", "Remember/");
            assertThat(root.resolve("index.html")).isRegularFile();
            assertThat(Files.readString(root.resolve("index.html"))).contains("Prepare Quarterly Report", "Tasks/", "Exports/", "Trash/");

            Path details = root.resolve("Tasks/Prepare Quarterly Report [7]/Task Details.txt");
            assertThat(details).isRegularFile();
            assertThat(Files.readString(details)).contains("Task: Prepare Quarterly Report", "Gather Q4 metrics");

            var rememberId = java.util.UUID.randomUUID();
            Path staged = storage.stageRememberAttachment(rememberId, "notes.txt", "hello world".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            assertThat(staged).isRegularFile();
            assertThat(Files.readString(staged)).isEqualTo("hello world");
            assertThat(staged.getParent().getFileName().toString()).isEqualTo("Remember");
        } finally {
            com.productivity.core.security.Workspace.leave();
        }
    }
}
