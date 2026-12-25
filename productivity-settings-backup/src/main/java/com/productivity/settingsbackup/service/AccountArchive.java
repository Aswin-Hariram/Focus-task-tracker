package com.productivity.settingsbackup.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.productivity.core.port.AccountPort;
import com.productivity.core.security.Workspace;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AccountArchive {
    private static final Logger LOG = LoggerFactory.getLogger(AccountArchive.class);
    public static final String MANIFEST = "focus-account-v3.json";
    private static final List<String> CORE_TABLES = List.of("categories", "tasks", "progress_updates", "attachments",
            "reference_links", "task_iterations", "task_time_logs", "task_activity");
    private static final List<String> TABLES = List.of("categories", "tasks", "progress_updates", "attachments",
            "reference_links", "task_iterations", "task_time_logs", "task_activity", "deleted_tasks",
            "trash_operations", "trash_file_cleanup", "leave_requests", "daily_work_log",
            "work_holidays", "workspace_settings", "remember_collections", "remember_items", "remember_item_tasks", "remember_blocks",
            "procedure_runs", "remember_attachments", "remember_vault_config", "remember_vault_entries", "remember_vault_files");
    private static final Set<String> WINDOWS_RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    );

    @Autowired @Lazy
    private AccountPort accounts;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final FocusStorage storage;
    private final Path base;

    AccountArchive(JdbcTemplate jdbc, ObjectMapper mapper, FocusStorage storage,
                   @Value("${app.storage.root}") String base) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.storage = storage;
        this.base = Path.of(base).toAbsolutePath().normalize();
    }

    boolean supported() {
        return Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)
                c -> c.getMetaData().getDatabaseProductName().equals("PostgreSQL")));
    }

    private Map<String, Path> roots(Path selected) throws IOException {
        Map<String, Path> roots = new LinkedHashMap<>();
        for (String name : List.of("task-attachments", "progress-attachments", "exports"))
            roots.put(name, Workspace.directory(base.resolve(name)));
        Path location = selected != null ? selected : base.resolve("workspace-files");
        roots.put("files", storage.workspaceFolder(location));
        roots.put("index", storage.indexDirectory(location));
        return roots;
    }

    private static boolean hasIdentity(String table) {
        return !Set.of("deleted_tasks", "workspace_settings", "trash_file_cleanup",
                "daily_work_log", "work_holidays", "remember_collections", "remember_items", "remember_item_tasks", "remember_blocks",
                "procedure_runs", "remember_attachments", "remember_vault_config", "remember_vault_entries", "remember_vault_files").contains(table);
    }

    private void checkSchema() throws IOException {
        if (!Workspace.schema(Workspace.current()).equals(jdbc.queryForObject("select current_schema()", String.class)))
            throw new IOException("Account database selection failed.");
        var tables = jdbc.queryForList("select tablename from pg_tables where schemaname=current_schema()", String.class);
        if (!new HashSet<>(tables).containsAll(TABLES)) throw new IOException("Unsupported workspace schema.");
    }

    private int currentSchemaVersion() {
        try {
            Integer version = jdbc.queryForObject(
                    "select coalesce(max(cast(version as integer)), 0) from flyway_schema_history where success = true and version ~ '^[0-9]+$'",
                    Integer.class);
            return version != null ? version : 0;
        } catch (Exception ex) {
            return 0;
        }
    }

    void write(OutputStream out) throws IOException {
        checkSchema();
        var manifest = mapper.createObjectNode();
        manifest.put("schemaVersion", currentSchemaVersion());
        if (accounts != null && Workspace.current() != null) {
            var account = accounts.findRecord(Workspace.current());
            if (account != null) {
                var accountNode = manifest.putObject("account");
                accountNode.put("id", account.id().toString());
                accountNode.put("email", account.email());
                accountNode.put("fullName", account.fullName());
                accountNode.put("salt", account.salt());
                accountNode.put("passwordHash", account.passwordHash());
            }
        }
        var tables = manifest.putObject("tables");
        var inventory = manifest.putArray("files");
        var sequences = manifest.putObject("sequences");
        for (String table : TABLES) {
            String json = jdbc.queryForObject("select coalesce(json_agg(t),'[]')::text from " + table + " t", String.class);
            tables.set(table, mapper.readTree(json));
            if (hasIdentity(table)) sequences.put(table, jdbc.queryForObject(
                    "select last_value - case when is_called then 0 else 1 end from " + table + "_id_seq", Long.class));
        }
        Map<String, Path> directories = roots(storage.location());
        verifyAttachments(tables, directories);
        try (var zip = new ZipOutputStream(out)) {
            int id = 0;
            for (var group : directories.entrySet()) {
                Path root = group.getValue();
                if (Files.notExists(root)) continue;
                try (var walk = Files.walk(root)) {
                    for (Path path : (Iterable<Path>) walk::iterator) {
                        if (Files.isSymbolicLink(path)) throw new IOException("Workspace contains a symbolic link: " + path);
                        if (path.equals(root)) continue;
                        var item = inventory.addObject();
                        item.put("group", group.getKey());
                        item.put("path", root.relativize(path).toString().replace(File.separatorChar, '/'));
                        if (Files.isDirectory(path)) continue;
                        if (!Files.isRegularFile(path)) throw new IOException("Unsupported workspace file: " + path);
                        String entry = "payload/" + (++id);
                        item.put("entry", entry);
                        zip.putNextEntry(new ZipEntry(entry));
                        var hash = digest();
                        try (var input = new DigestInputStream(Files.newInputStream(path), hash)) { input.transferTo(zip); }
                        zip.closeEntry();
                        item.put("sha256", HexFormat.of().formatHex(hash.digest()));
                    }
                }
            }
            byte[] metadata = mapper.writeValueAsBytes(manifest);
            zip.putNextEntry(new ZipEntry("manifest.sha256"));
            zip.write(digest().digest(metadata));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(MANIFEST));
            zip.write(metadata);
            zip.closeEntry();
        }
    }

    private void verifyAttachments(JsonNode tables, Map<String, Path> dirs) throws IOException {
        for (var row : tables.path("attachments"))
            verifyFile(row.path("stored_name").asText(), row.path("size_bytes").asLong(-1), dirs);
        for (var row : tables.path("deleted_tasks")) {
            var snapshot = mapper.readTree(row.path("snapshot").asText());
            for (var attachment : snapshot.path("attachments"))
                verifyFile(attachment.path("storedName").asText(), attachment.path("data").path("sizeBytes").asLong(-1), dirs);
        }
    }

    private static void verifyFile(String name, long size, Map<String, Path> dirs) throws IOException {
        if (name.isBlank() || name.contains("/") || name.contains("\\") || name.equals(".") || name.equals(".."))
            throw new IOException("Invalid attachment storage name.");
        for (String group : List.of("task-attachments", "progress-attachments")) {
            Path file = dirs.get(group).resolve(name);
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == size) return;
        }
        throw new IOException("Missing or incomplete attachment: " + name);
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    ObjectNode readVerifiedManifest(ZipFile zip) throws IOException {
        var checksum = zip.getEntry("manifest.sha256");
        var manifestEntry = zip.getEntry(MANIFEST);
        if (checksum == null || checksum.getSize() != 32 || manifestEntry == null) {
            throw new IOException("Missing manifest checksum.");
        }
        try (var input = zip.getInputStream(manifestEntry); var expected = zip.getInputStream(checksum)) {
            int limit = 64 * 1024 * 1024;
            if (manifestEntry.getSize() > limit) throw new IOException("Workspace manifest exceeds 64 MiB.");
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Workspace manifest exceeds 64 MiB.");
            if (!MessageDigest.isEqual(digest().digest(bytes), expected.readNBytes(33))) {
                throw new IOException("Damaged workspace manifest.");
            }
            return mapper.readValue(bytes, ObjectNode.class);
        }
    }

    BackupService.RestoreResult restore(ZipFile zip, Path destination) throws IOException {
        checkSchema();
        ObjectNode manifest = readVerifiedManifest(zip);
        var tables = manifest.path("tables");
        for (String table : CORE_TABLES) {
            if (!tables.path(table).isArray()) throw new IOException("Missing records for " + table);
        }
        if (!manifest.path("files").isArray()) throw new IOException("Missing workspace file inventory.");
        int backupSchema = manifest.path("schemaVersion").asInt(0);
        int localSchema = currentSchemaVersion();
        if (backupSchema > localSchema && localSchema > 0) {
            LOG.info("Restoring archive from newer schema v{} into v{} using compatible columns", backupSchema, localSchema);
        }

        Map<String, Swap> swaps = new LinkedHashMap<>();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            public void afterCompletion(int status) {
                for (Swap swap : swaps.values()) {
                    try { swap.finish(status == STATUS_COMMITTED); }
                    catch (IOException ex) { LOG.error("Could not finish workspace recovery at {}", swap.temp, ex); }
                }
            }
        });
        for (var group : roots(destination == null ? storage.location() : destination).entrySet()) {
            swaps.put(group.getKey(), new Swap(group.getValue()));
        }
        Set<String> entries = new HashSet<>(Set.of(MANIFEST, "manifest.sha256"));
        long remainingBytes = 16L * 1024 * 1024 * 1024;
        Set<Path> paths = new HashSet<>();
        boolean windowsHost = File.separatorChar == '\\';
        for (var item : manifest.path("files")) {
            String group = item.path("group").asText();
            Swap swap = swaps.get(group);
            if (swap == null) throw new IOException("Unknown archive directory.");
            String relative = item.path("path").asText();
            if (relative.isBlank() || relative.contains("\\") || Path.of(relative).isAbsolute()) {
                throw new IOException("Invalid archive path.");
            }
            String targetRelative = "files".equals(group) && windowsHost
                    ? sanitizeRelativePathForWindows(relative) : relative;
            Path file = swap.staged.resolve(targetRelative).normalize();
            if (!file.startsWith(swap.staged) || file.equals(swap.staged)) {
                throw new IOException("Invalid archive path.");
            }
            if (!item.has("entry")) {
                paths.add(file);
                Files.createDirectories(file);
                continue;
            }
            if (!paths.add(file)) {
                if ("files".equals(group) && windowsHost) {
                    file = disambiguateFilePath(swap.staged, file, paths);
                } else {
                    throw new IOException("Invalid archive path.");
                }
            }
            String name = item.path("entry").asText();
            if (!name.matches("payload/[0-9]+") || !entries.add(name) || zip.getEntry(name) == null)
                throw new IOException("Missing or duplicate file payload.");
            Files.createDirectories(file.getParent());
            var hash = digest();
            var entry = zip.getEntry(name);
            if (entry.getSize() < 0 || entry.getSize() > remainingBytes) throw new IOException("Archive exceeds the 16 GiB restore limit.");
            long written = 0;
            try (var input = new DigestInputStream(zip.getInputStream(entry), hash);
                 var output = Files.newOutputStream(file, java.nio.file.StandardOpenOption.CREATE_NEW)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    written += count;
                    if (written > entry.getSize()) throw new IOException("Invalid file payload size.");
                    output.write(buffer, 0, count);
                }
                if (written != entry.getSize()) throw new IOException("Incomplete file payload.");
                remainingBytes -= written;
            }
            if (!HexFormat.of().formatHex(hash.digest()).equals(item.path("sha256").asText()))
                throw new IOException("Damaged file: " + relative);
        }
        Map<String, Path> staged = new HashMap<>();
        swaps.forEach((name, swap) -> staged.put(name, swap.staged));
        verifyAttachments(tables, staged);
        if (zip.size() != entries.size()) throw new IOException("Unexpected archive entries.");
        jdbc.execute("set local focus.skip_task_activity = 'true'");
        jdbc.execute("lock table " + String.join(",", TABLES) + " in exclusive mode");
        for (int i = TABLES.size() - 1; i >= 0; i--) jdbc.update("delete from " + TABLES.get(i));
        for (String table : TABLES) {
            JsonNode rowsNode = tables.path(table);
            if (rowsNode.isArray() && rowsNode.size() > 0) {
                List<String> cols = matchingTableColumns(table, rowsNode);
                if (!cols.isEmpty()) {
                    String columnList = String.join(", ", cols);
                    jdbc.update("insert into " + table + " (" + columnList + ") select " + columnList
                            + " from json_populate_recordset(null::" + table + ", cast(? as json))", rowsNode.toString());
                }
            } else if (!rowsNode.isArray() && "workspace_settings".equals(table)) {
                jdbc.update("insert into workspace_settings (id, demo_seed_disabled) values (1, false)");
            }
            if ("workspace_settings".equals(table)) {
                Integer settingsCount = jdbc.queryForObject("select count(*) from workspace_settings where id = 1", Integer.class);
                if (settingsCount == null || settingsCount == 0) {
                    jdbc.update("insert into workspace_settings (id, demo_seed_disabled) values (1, false)");
                }
            }
            if (hasIdentity(table)) {
                long high = Math.max(manifest.path("sequences").path(table).asLong(0),
                        jdbc.queryForObject("select coalesce(max(id),0) from " + table, Long.class));
                if (high == Long.MAX_VALUE) throw new IOException("Invalid identity sequence.");
                jdbc.execute("alter table " + table + " alter column id restart with " + (high + 1));
            }
        }
        if (backupSchema < 49 && !tables.path("remember_items").isArray()) {
            // Flyway ran before the legacy rows were restored. Reuse its original backfill.
            var migration = new org.springframework.core.io.ClassPathResource("db/migration/V49__remember.sql");
            try (var stream = migration.getInputStream()) {
                String sql = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                int backfill = sql.indexOf("insert into remember_items");
                if (backfill < 0) throw new IOException("Remember backfill is missing from the migration.");
                for (String statement : sql.substring(backfill).split(";")) {
                    if (!statement.isBlank()) jdbc.update(statement);
                }
            }
        }
        if (!tables.path("remember_item_tasks").isArray()) {
            jdbc.update("""
                    insert into remember_item_tasks(item_id, task_id, sort_order)
                    select id, source_task_id, 0 from remember_items
                    where source_task_id is not null
                    on conflict do nothing
                    """);
        }
        if (!tables.path("daily_work_log").isArray()) {
            if (tables.path("work_day_reasons").isArray()) {
                jdbc.update("""
                        insert into daily_work_log(work_date, reason)
                        select work_date, reason from json_populate_recordset(null::daily_work_log, cast(? as json))
                        """, tables.path("work_day_reasons").toString());
            }
            if (tables.path("work_activity_days").isArray()) {
                jdbc.update("""
                        insert into daily_work_log(work_date, active)
                        select work_date, true from json_populate_recordset(null::daily_work_log, cast(? as json))
                        on conflict (work_date) do update set active = true
                        """, tables.path("work_activity_days").toString());
            }
        }
        jdbc.update("""
                insert into daily_work_log(work_date, active)
                select distinct work_date, true from work_activity_dates
                on conflict (work_date) do update set active = true where not daily_work_log.active
                """);
        for (Swap swap : swaps.values()) swap.install();
        return new BackupService.RestoreResult(tables.get("categories").size(), tables.get("tasks").size(),
                tables.get("progress_updates").size(), tables.get("attachments").size(), true);
    }

    private List<String> matchingTableColumns(String table, JsonNode rowsNode) throws IOException {
        List<String> schemaColumns = jdbc.queryForList("""
                select column_name
                from information_schema.columns
                where table_schema = current_schema() and table_name = ?
                order by ordinal_position
                """, String.class, table);
        Set<String> jsonFields = new HashSet<>();
        for (JsonNode row : rowsNode) {
            if (row.isObject()) {
                row.fieldNames().forEachRemaining(jsonFields::add);
            }
        }
        List<String> matched = new ArrayList<>();
        for (String col : schemaColumns) {
            if (!col.matches("[a-z0-9_]+")) {
                throw new IOException("Invalid column metadata for " + table);
            }
            if (jsonFields.contains(col)) {
                matched.add(col);
            }
        }
        return matched;
    }

    public static String sanitizeRelativePathForWindows(String relative) {
        String[] parts = relative.split("/");
        List<String> clean = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) continue;
            clean.add(sanitizeWindowsSegment(part));
        }
        return clean.isEmpty() ? "file" : String.join("/", clean);
    }

    private static String sanitizeWindowsSegment(String segment) {
        String cleaned = segment.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "_").replaceAll("[. ]+$", "");
        if (cleaned.isEmpty()) cleaned = "file";
        int dot = cleaned.indexOf('.');
        String stem = dot < 0 ? cleaned : cleaned.substring(0, dot);
        if (WINDOWS_RESERVED_NAMES.contains(stem.toUpperCase(Locale.ROOT))) {
            cleaned = "_" + cleaned;
        }
        return cleaned;
    }

    private static Path disambiguateFilePath(Path root, Path file, Set<Path> used) throws IOException {
        Path parent = file.getParent();
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String baseName = dot <= 0 ? name : name.substring(0, dot);
        String ext = dot <= 0 ? "" : name.substring(dot);
        for (int n = 2; n < 10_000; n++) {
            Path candidate = parent.resolve(baseName + " (" + n + ")" + ext).normalize();
            if (candidate.startsWith(root) && used.add(candidate)) {
                return candidate;
            }
        }
        throw new IOException("Too many filename collisions while restoring workspace files.");
    }

    private static final class Swap {
        final Path target, temp, staged, original;
        boolean installed;
        Swap(Path target) throws IOException {
            this.target = target;
            Files.createDirectories(target.getParent());
            temp = Files.createTempDirectory(target.getParent(), ".focus-restore-");
            staged = Files.createDirectory(temp.resolve("new"));
            original = temp.resolve("original");
        }
        void install() throws IOException {
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) Files.move(target, original, StandardCopyOption.ATOMIC_MOVE);
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
            installed = true;
        }
        void finish(boolean committed) throws IOException {
            if (!committed) {
                if (installed) Files.move(target, staged, StandardCopyOption.ATOMIC_MOVE);
                if (Files.exists(original)) Files.move(original, target, StandardCopyOption.ATOMIC_MOVE);
            }
            try (var walk = Files.walk(temp)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }
}
