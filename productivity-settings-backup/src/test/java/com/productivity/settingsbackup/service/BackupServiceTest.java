package com.productivity.settingsbackup.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.repository.AttachmentRepository;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.core.security.Workspace;
import com.productivity.category.repository.CategoryRepository;
import com.productivity.progress.repository.ProgressUpdateRepository;
import com.productivity.settingsbackup.controller.DataManagementController;
import com.productivity.task.repository.TaskActivityRepository;
import com.productivity.task.repository.TaskIterationRepository;
import com.productivity.task.repository.TaskRepository;
import com.productivity.task.repository.TaskTimeLogRepository;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class BackupServiceTest {
    @TempDir Path directory;

    @Test
    void rejectsAnOversizedBackupBeforeWritingTheArchive() {
        var attachments = mock(AttachmentRepository.class);
        when(attachments.findAll()).thenReturn(Collections.nCopies(10_000, new Attachment()));
        var output = new ByteArrayOutputStream();

        assertThatThrownBy(() -> service(attachments).createBackup(output))
                .isInstanceOf(BackupService.BackupEntryLimitException.class)
                .hasMessageContaining("9999 attachments");
        assertThat(output.size()).isZero();
    }

    @Test
    void respondsWithAnErrorInsteadOfADownloadForOversizedBackups() throws Exception {
        var attachments = mock(AttachmentRepository.class);
        when(attachments.findAll()).thenReturn(Collections.nCopies(10_000, new Attachment()));
        var response = new MockHttpServletResponse();

        new DataManagementController(service(attachments)).backup(response);

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getHeader("Content-Disposition")).isNull();
        assertThat(response.getContentType()).startsWith("text/plain");
        assertThat(response.getContentAsString()).contains("9999 attachments");
    }

    @Test
    void keepsTheLocalWindowsZipOutsideTheArchivedWorkspaceAndStreamsTheSameBytes() throws Exception {
        var documents = directory.resolve("Documents");
        var storage = spy(new FocusStorage(directory.toString(), documents.toString(), mock(TaskRepository.class),
                mock(ProgressUpdateRepository.class), mock(TaskActivityRepository.class),
                mock(AttachmentService.class), mock(ReferenceLinkRepository.class)));
        var controller = new DataManagementController(service(mock(AttachmentRepository.class)), null, null, storage);

        Workspace.enter(java.util.UUID.randomUUID());
        try {
            Path backupFolder = storage.backupFolder();
            assertThat(backupFolder.startsWith(documents.resolve("focus/Backups"))).isTrue();
            assertThat(backupFolder.startsWith(storage.workspaceFolder(documents))).isFalse();
            doReturn(backupFolder).when(storage).windowsBackupFolder();

            var local = new MockHttpServletRequest("GET", "/settings/data/backup");
            var localResponse = new MockHttpServletResponse();
            controller.backup(local, localResponse);
            assertThat(localResponse.getStatus()).isEqualTo(200);
            try (var files = Files.list(backupFolder)) {
                Path saved = files.findFirst().orElseThrow();
                assertThat(saved.getFileName().toString()).endsWith(".zip");
                assertThat(Files.readAllBytes(saved)).isEqualTo(localResponse.getContentAsByteArray());
                try (var archive = new ZipFile(saved.toFile())) {
                    assertThat(archive.size()).isPositive();
                }
            }

            var remote = new MockHttpServletRequest("GET", "/settings/data/backup");
            remote.setRemoteAddr("192.0.2.1");
            var remoteResponse = new MockHttpServletResponse();
            controller.backup(remote, remoteResponse);
            assertThat(remoteResponse.getStatus()).isEqualTo(200);

            assertThatThrownBy(() -> storage.saveBackup(output -> {
                output.write(1);
                throw new IOException("Interrupted write");
            })).isInstanceOf(IOException.class);
            try (var files = Files.list(backupFolder)) {
                assertThat(files.count()).isEqualTo(1);
            }
        } finally {
            Workspace.leave();
        }
    }

    @Test
    void exportsTheMaximumAttachmentCountWithRoomForTheManifest() throws Exception {
        var attachments = mock(AttachmentRepository.class);
        Path files = Files.createDirectory(directory.resolve("task-attachments"));
        Files.createFile(files.resolve("empty.bin"));
        when(attachments.findAll()).thenReturn(IntStream.rangeClosed(1, 9_999).mapToObj(id -> {
            var attachment = new Attachment();
            attachment.setId((long) id);
            attachment.setStoredName("empty.bin");
            return attachment;
        }).toList());
        Path archive = directory.resolve("backup.zip");

        service(attachments).createBackup(Files.newOutputStream(archive));

        try (var zip = new ZipFile(archive.toFile())) {
            assertThat(zip.size()).isEqualTo(10_000);
            assertThat(zip.getEntry("focus-backup.json")).isNotNull();
            assertThat(zip.getEntry("attachments/9999.bin")).isNotNull();
        }
    }

    @Test
    void failedLegacyRestoreKeepsOriginalExportAndRemovesNewExport() throws Exception {
        var backupService = service(mock(AttachmentRepository.class));
        var storage = mock(FocusStorage.class);
        Path destination = directory.toRealPath();
        when(storage.workspaceFolder(destination)).thenReturn(destination);
        doThrow(new IOException("Could not update the restore folder")).when(storage)
                .rememberRestoreFolder(destination, true);
        ReflectionTestUtils.setField(backupService, "focusStorage", storage);

        Path exports = Files.createDirectory(directory.resolve("Exports"));
        Path original = Files.writeString(exports.resolve("existing.csv"), "original");
        String manifest = """
                {"version":3,"categories":[],"tasks":[],"progressUpdates":[],"attachments":[],"links":[],
                 "exports":[{"relativePath":"existing.csv","entryName":"exports/0.bin","sizeBytes":3},
                            {"relativePath":"new.csv","entryName":"exports/1.bin","sizeBytes":3}]}
                """;
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            writeEntry(zip, "focus-backup.json", manifest);
            writeEntry(zip, "exports/0.bin", "new");
            writeEntry(zip, "exports/1.bin", "new");
        }
        var backup = new MockMultipartFile("backup", bytes.toByteArray());

        TransactionSynchronizationManager.initSynchronization();
        try {
            IOException failure = assertThrows(IOException.class, () -> backupService.restore(backup, destination));
            assertThat(failure).hasMessage("Could not update the restore folder");
            TransactionSynchronizationManager.getSynchronizations().forEach(synchronization ->
                    synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        assertThat(original).hasContent("original");
        try (var files = Files.list(exports)) {
            assertThat(files.toList()).containsExactly(original);
        }
    }

    private static void writeEntry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private BackupService service(AttachmentRepository attachments) {
        return new BackupService(mock(CategoryRepository.class), mock(TaskRepository.class),
                mock(TaskActivityRepository.class), mock(ProgressUpdateRepository.class), attachments,
                mock(ReferenceLinkRepository.class), mock(TaskTimeLogRepository.class),
                mock(TaskIterationRepository.class), new ObjectMapper().findAndRegisterModules(), null,
                directory.toString());
    }
}
