package com.productivity.app.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.productivity.core.security.Workspace;
import com.productivity.settingsbackup.service.AccountArchive;
import com.productivity.settingsbackup.service.BackupService;
import com.productivity.settingsbackup.service.FocusStorage;
import com.productivity.settingsbackup.service.WorkspacePreferencesService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = com.productivity.app.ProductivityApplication.class)
class AccountArchiveRoundTripTest {
    private static final EmbeddedPostgres DB;
    private static final Path ROOT;
    static {
        try {
            DB = EmbeddedPostgres.builder().setPort(0).start();
            ROOT = Files.createTempDirectory("focus-archive-test-");
        } catch (IOException ex) { throw new ExceptionInInitializerError(ex); }
    }
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB.getJdbcUrl("postgres","postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
        registry.add("app.storage.root", () -> ROOT.resolve("private").toString());
        registry.add("app.storage.default-location", () -> ROOT.resolve("Documents").toString());
    }
    @Autowired Accounts accounts;
    @Autowired JdbcTemplate jdbc;
    @Autowired FocusStorage storage;
    @Autowired BackupService backups;
    @Autowired WorkspacePreferencesService preferences;
    @Autowired ObjectMapper mapper;

    @Test
    void restoresStableIdsTrashSettingsAndFinderFilesAcrossAccounts() throws Exception {
        UUID source = accounts.create("Source", "source@test.invalid", "Password123");
        UUID target = accounts.create("Target", "target@test.invalid", "Password123");
        accounts.prepare(source);
        accounts.prepare(target);
        Workspace.enter(source);
        try {
            storage.syncAll();
            jdbc.update("insert into categories(id,name,color,created_at,updated_at) values(42,'Work','#123456',now(),now())");
            jdbc.update("insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at) values (71,'Test task',current_date,'IN_PROGRESS','HIGH',42,now(),now())");
            jdbc.update("insert into progress_updates(id,task_id,description,recorded_at,created_at,updated_at) values(74,71,'Update',now(),now(),now())");
            jdbc.update("insert into attachments(id,task_id,progress_update_id,original_name,stored_name,content_type,size_bytes,created_at,updated_at) values (77,71,74,'note.txt','note.txt','text/plain',5,now(),now())");
            Path blobs = Workspace.directory(ROOT.resolve("private/progress-attachments"));
            Files.createDirectories(blobs);
            Files.writeString(blobs.resolve("note.txt"), "hello");
            jdbc.update("insert into trash_operations(action,task_count) values('PURGED',7)");
            jdbc.update("update workspace_settings set purged_reset_after_id=123, annual_entitlement=18");
            jdbc.update("""
                    insert into leave_requests(id, requested_on, request_type, category, start_date, end_date,
                                               half_day, note, status)
                    values (83, current_date, 'LEAVE', 'ANNUAL', current_date, current_date, true, 'Personal', 'LEAVE')
                    """);
            assertThat(jdbc.queryForObject("select activity_revision from daily_work_log where work_date=current_date",
                    Long.class)).isPositive();
            assertThat(jdbc.update("""
                    update daily_work_log set leave_request_id=83, reason='LEAVE', leave_category='ANNUAL', half_day=true
                    where work_date=current_date
                    """)).isEqualTo(1);
            preferences.update("dark", true, "tasks", "{\"status\":\"IN_PROGRESS\"}");
            preferences.updateUploadLimit(25L * 1024L * 1024L);
            UUID rememberItem = UUID.randomUUID();
            UUID rememberBlock = UUID.randomUUID();
            UUID rememberAttachment = UUID.randomUUID();
            UUID vaultEntry = UUID.randomUUID();
            UUID vaultFile = UUID.randomUUID();
            byte[] attachmentBytes = new byte[] {0x00, 0x01, 0x02, 0x7f, (byte) 0xfe};
            byte[] vaultFileBytes = new byte[] {0x09, 0x08, 0x07, 0x06, 0x05};
            jdbc.update("insert into remember_collections(name) values ('Runbooks')");
            jdbc.update("""
                    insert into remember_items(id, title, description, collection, tags, state, pinned)
                    values (?, 'Deploy checklist', 'Steps for release', 'Runbooks', 'ops,release', 'active', true)
                    """, rememberItem);
            jdbc.update("""
                    insert into remember_item_tasks(item_id, task_id, sort_order)
                    values (?, 71, 0)
                    """, rememberItem);
            jdbc.update("""
                    insert into remember_blocks(id, item_id, type, title, body, sort_order)
                    values (?, ?, 'text', 'Note', 'Verify backups before rollout', 0)
                    """, rememberBlock, rememberItem);
            jdbc.update("""
                    insert into remember_attachments(id, item_id, file_name, content_type, size_bytes, content)
                    values (?, ?, 'rollout.bin', 'application/octet-stream', ?, ?)
                    """, rememberAttachment, rememberItem, attachmentBytes.length, attachmentBytes);
            jdbc.update("""
                    insert into remember_vault_config(id, salt, iterations, verifier_iv, verifier_ct)
                    values (1, 'c2FsdA==', 100000, 'aXZpdi==', 'Y3Q=')
                    """);
            jdbc.update("""
                    insert into remember_vault_entries(id, iv, ciphertext)
                    values (?, 'aXZpdi==', 'c2VjcmV0')
                    """, vaultEntry);
            jdbc.update("""
                    insert into remember_vault_files(id, entry_id, meta_iv, meta_ct, file_iv, size_bytes, content)
                    values (?, ?, 'bWV0YWl2', 'bWV0YWN0', 'ZmlsZWl2', ?, ?)
                    """, vaultFile, vaultEntry, vaultFileBytes.length, vaultFileBytes);
            Path file = storage.workspaceFolder(storage.location()).resolve("Exports/Tasks/edited.txt");
            Files.writeString(file,"Edited directly in Finder");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            backups.createBackup(bytes);
            Workspace.enter(target);
            storage.syncAll();
            var result = backups.restore(new MockMultipartFile("backup",bytes.toByteArray()));
            assertThat(result.fullAccount()).isTrue();
            assertThat(jdbc.queryForObject("select progress_update_id from attachments where id=77", Long.class)).isEqualTo(74L);
            assertThat(Files.readString(Workspace.directory(ROOT.resolve("private/progress-attachments")).resolve("note.txt"))).isEqualTo("hello");
            assertThat(jdbc.queryForObject("select name from categories where id=42",String.class)).isEqualTo("Work");
            assertThat(jdbc.queryForObject("select sum(task_count) from trash_operations",Integer.class)).isEqualTo(7);
            assertThat(jdbc.queryForObject("select purged_reset_after_id from workspace_settings",Integer.class)).isEqualTo(123);
            assertThat(jdbc.queryForObject("select annual_entitlement from workspace_settings", Integer.class)).isEqualTo(18);
            assertThat(jdbc.queryForObject("select leave_request_id from daily_work_log where work_date=current_date",
                    Long.class)).isEqualTo(83L);
            assertThat(jdbc.queryForObject("select status from leave_requests where id=83", String.class)).isEqualTo("LEAVE");
            assertThat(preferences.current().themePreference()).isEqualTo("dark");
            assertThat(preferences.current().sidebarCollapsed()).isTrue();
            assertThat(preferences.current().uiPreferences()).contains("IN_PROGRESS");
            assertThat(preferences.current().maxUploadBytes()).isEqualTo(25L * 1024L * 1024L);
            assertThat(Files.readString(storage.workspaceFolder(storage.location()).resolve("Exports/Tasks/edited.txt")))
                    .isEqualTo("Edited directly in Finder");
            assertThat(jdbc.queryForObject("select title from remember_items where id = ?", String.class, rememberItem))
                    .isEqualTo("Deploy checklist");
            assertThat(jdbc.queryForObject("select task_id from remember_item_tasks where item_id = ?", Long.class, rememberItem))
                    .isEqualTo(71L);
            assertThat(jdbc.queryForObject("select body from remember_blocks where id = ?", String.class, rememberBlock))
                    .isEqualTo("Verify backups before rollout");
            assertThat(jdbc.queryForObject("select content from remember_attachments where id = ?", byte[].class, rememberAttachment))
                    .isEqualTo(attachmentBytes);
            assertThat(jdbc.queryForObject("select count(*) from remember_vault_config where id = 1", Integer.class))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("select ciphertext from remember_vault_entries where id = ?", String.class, vaultEntry))
                    .isEqualTo("c2VjcmV0");
            assertThat(jdbc.queryForObject("select content from remember_vault_files where id = ?", byte[].class, vaultFile))
                    .isEqualTo(vaultFileBytes);
        } finally { Workspace.leave(); }
    }

    @Test
    void restoresOlderSchemaArchiveMissingNewColumnsAndSupportsOneStepNewDeviceAccountRestore() throws Exception {
        UUID original = accounts.create("Device A User", "devicea@test.invalid", "Password123");
        accounts.prepare(original);
        byte[] archiveBytes;
        Workspace.enter(original);
        try {
            storage.syncAll();
            jdbc.update("insert into categories(id,name,color,created_at,updated_at) values(10,'Migration','#2563eb',now(),now())");
            jdbc.update("insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at) values (20,'Portable Task',current_date,'YET_TO_START','MEDIUM',10,now(),now())");
            jdbc.update("""
                    insert into progress_updates(task_id, description, reminder, recorded_at, created_at, updated_at)
                    values (20, 'Legacy progress', 'Check the restored reminder', now(), now(), now())
                    """);
            preferences.update("light", true, null, null);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            backups.createBackup(out);
            archiveBytes = out.toByteArray();
        } finally {
            Workspace.leave();
        }

        // Preview exposes the archived identity before provisioning
        var backupFile = new MockMultipartFile("backup", "focus-backup.zip", "application/zip", archiveBytes);
        assertThat(backups.inspectBackupUsers(backupFile)).containsExactly(new BackupService.BackupUser("devicea@test.invalid", "Device A User"));
        assertThatThrownBy(() -> backups.prepareAccountForRestore(backupFile, "devicea@test.invalid", "Password123", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already registered");

        // Confirmed replace on an existing account requires its current password and replaces its workspace
        assertThatThrownBy(() -> backups.prepareAccountForRestore(backupFile, "devicea@test.invalid", "WrongPass1", null, null, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("incorrect");
        Workspace.enter(original);
        try {
            jdbc.update("insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at) values (21,'Extra Before Replace',current_date,'YET_TO_START','LOW',10,now(),now())");
        } finally {
            Workspace.leave();
        }
        var replaceTarget = backups.prepareAccountForRestore(backupFile, "devicea@test.invalid", "Password123", null, null, true);
        assertThat(replaceTarget.id()).isEqualTo(original);
        assertThat(replaceTarget.created()).isFalse();
        Workspace.enter(replaceTarget.id());
        try {
            backups.restore(backupFile);
            assertThat(jdbc.queryForObject("select count(*) from tasks where id=21", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select name from tasks where id=20", String.class)).isEqualTo("Portable Task");
        } finally {
            Workspace.leave();
        }

        // Simulate switching to Device B where original account does not exist yet
        accounts.delete(original);
        assertThatThrownBy(() -> backups.prepareAccountForRestore(backupFile, "other@test.invalid", null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match");

        Path deviceBFolder = Files.createDirectories(ROOT.resolve("DeviceB-Docs"));
        assertThatThrownBy(() -> backups.prepareAccountForRestore(backupFile, "devicea@test.invalid", "incorrect", null, deviceBFolder))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("password");
        var provisioned = backups.prepareAccountForRestore(backupFile, "devicea@test.invalid", "Password123", null, deviceBFolder);
        assertThat(provisioned.id()).isEqualTo(original);
        assertThat(provisioned.fullName()).isEqualTo("Device A User");

        Workspace.enter(provisioned.id());
        try {
            var res = backups.restore(backupFile, deviceBFolder);
            assertThat(res.fullAccount()).isTrue();
            assertThat(jdbc.queryForObject("select name from tasks where id=20", String.class)).isEqualTo("Portable Task");
            assertThat(preferences.current().themePreference()).isEqualTo("light");
            assertThat(preferences.current().sidebarCollapsed()).isTrue();
        } finally {
            Workspace.leave();
        }

        // Simulate an older v3 archive where workspace_settings lacks V21 columns and has an unknown future column
        Path tmpArchive = Files.createTempFile("older-v3-", ".zip");
        Path rewrittenArchive = Files.createTempFile("older-v3-rewritten-", ".zip");
        try {
            Files.write(tmpArchive, archiveBytes);
            try (ZipFile zip = new ZipFile(tmpArchive.toFile());
                 ZipOutputStream outZip = new ZipOutputStream(Files.newOutputStream(rewrittenArchive))) {
                ObjectNode manifest = null;
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    if (e.getName().equals(AccountArchive.MANIFEST)) {
                        manifest = mapper.readValue(zip.getInputStream(e), ObjectNode.class);
                    } else if (!e.getName().equals("manifest.sha256")) {
                        outZip.putNextEntry(new ZipEntry(e.getName()));
                        zip.getInputStream(e).transferTo(outZip);
                        outZip.closeEntry();
                    }
                }
                manifest.put("schemaVersion", 19);
                ObjectNode wsRow = (ObjectNode) ((ArrayNode) manifest.path("tables").path("workspace_settings")).get(0);
                wsRow.remove("theme_preference");
                wsRow.remove("sidebar_collapsed");
                wsRow.remove("ui_preferences");
                wsRow.remove("max_upload_bytes");
                wsRow.put("unknown_future_col", "ignored");
                ((ObjectNode) manifest.path("tables")).remove(List.of("trash_file_cleanup", "remember_collections",
                        "remember_items", "remember_item_tasks", "remember_blocks", "procedure_runs",
                        "remember_attachments", "remember_vault_config", "remember_vault_entries", "remember_vault_files"));
                byte[] bytes = mapper.writeValueAsBytes(manifest);
                outZip.putNextEntry(new ZipEntry("manifest.sha256"));
                outZip.write(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
                outZip.closeEntry();
                outZip.putNextEntry(new ZipEntry(AccountArchive.MANIFEST));
                outZip.write(bytes);
                outZip.closeEntry();
            }
            var compatFile = new MockMultipartFile("backup", "compat.zip", "application/zip", Files.readAllBytes(rewrittenArchive));
            Workspace.enter(provisioned.id());
            try {
                backups.restore(compatFile, deviceBFolder);
                assertThat(jdbc.queryForObject("""
                        select b.body from remember_items i join remember_blocks b on b.item_id = i.id
                        where i.source_task_id = 20
                        """, String.class)).isEqualTo("Check the restored reminder");
                assertThat(preferences.current().themePreference()).isEqualTo("auto");
                assertThat(preferences.current().sidebarCollapsed()).isFalse();
                assertThat(preferences.current().maxUploadBytes()).isEqualTo(-1L);
            } finally {
                Workspace.leave();
            }
        } finally {
            Files.deleteIfExists(tmpArchive);
            Files.deleteIfExists(rewrittenArchive);
        }
    }

    @Test
    void migratesExistingWorkspacesAtStartupAndInstallsTaskActivityTrigger() {
        UUID existing = accounts.create("Existing", "existing@test.invalid", "Password123");
        accounts.prepare(existing);
        accounts.migrateExistingWorkspaces();

        Workspace.enter(existing);
        try {
            jdbc.update("insert into categories(id,name,color,created_at,updated_at) values(55,'Migrate','#112233',now(),now())");
            jdbc.update("insert into tasks(id,name,planned_date,status,priority,category_id,created_at,updated_at) values (88,'Triggered Task',current_date,'YET_TO_START','MEDIUM',55,now(),now())");
            Integer activityCount = jdbc.queryForObject(
                    "select count(*) from task_activity where task_id = 88 and action = 'CREATED'", Integer.class);
            assertThat(activityCount).isEqualTo(1);
        } finally {
            Workspace.leave();
        }
    }

    @Test
    void sanitizesCrossOsWindowsPathsWithoutThrowing() {
        assertThat(AccountArchive.sanitizeRelativePathForWindows("Exports/Tasks/my:report?.txt"))
                .isEqualTo("Exports/Tasks/my_report_.txt");
        assertThat(AccountArchive.sanitizeRelativePathForWindows("Exports/CON.txt"))
                .isEqualTo("Exports/_CON.txt");
    }
}
