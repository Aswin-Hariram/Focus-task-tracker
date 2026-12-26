package com.productivity.remember.controller;

import java.io.IOException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Zero-knowledge encrypted vault storage for the Remember module.
 * All secret payloads, file metadata, and file contents are encrypted client-side
 * with AES-256-GCM (PBKDF2-SHA256 derived key). The server only stores random salts,
 * IVs, base64 ciphertext, and encrypted binary blobs.
 */
@Controller
public class RememberVaultController {
    private static final Pattern BASE64 = Pattern.compile("^[A-Za-z0-9+/=]{1,131072}$");
    private static final long MAX_FILE_BYTES = 10L * 1024L * 1024L + 1024L;
    private static final int MAX_FILES_PER_ENTRY = 25;
    private final JdbcTemplate database;

    public RememberVaultController(JdbcTemplate database) {
        this.database = database;
    }

    @GetMapping("/remember/vault")
    @Transactional(readOnly = true)
    public ResponseEntity<VaultState> load() {
        var configs = database.query("""
                select salt, iterations, verifier_iv, verifier_ct
                from remember_vault_config where id = 1
                """, (row, index) -> new VaultConfig(
                row.getString("salt"),
                row.getInt("iterations"),
                row.getString("verifier_iv"),
                row.getString("verifier_ct")));
        if (configs.isEmpty()) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new VaultState(false, null, List.of(), List.of()));
        }
        var entries = database.query("""
                select id, iv, ciphertext, revision, pinned, created_at, updated_at
                from remember_vault_entries order by pinned desc, updated_at desc, id
                """, (row, index) -> new VaultEntry(
                row.getObject("id", UUID.class),
                row.getString("iv"),
                row.getString("ciphertext"),
                row.getLong("revision"),
                row.getBoolean("pinned"),
                iso(row.getTimestamp("created_at")),
                iso(row.getTimestamp("updated_at"))));
        var files = database.query("""
                select id, entry_id, meta_iv, meta_ct, file_iv, size_bytes, created_at
                from remember_vault_files order by created_at desc, id
                """, (row, index) -> new VaultFileMeta(
                row.getObject("id", UUID.class),
                row.getObject("entry_id", UUID.class),
                row.getString("meta_iv"),
                row.getString("meta_ct"),
                row.getString("file_iv"),
                row.getLong("size_bytes"),
                iso(row.getTimestamp("created_at"))));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new VaultState(true, configs.get(0), entries, files));
    }

    @PostMapping("/remember/vault/setup")
    @Transactional
    public ResponseEntity<Void> setup(@RequestBody VaultConfig input) {
        validateConfig(input);
        int inserted = database.update("""
                insert into remember_vault_config(id, salt, iterations, verifier_iv, verifier_ct)
                values (1, ?, ?, ?, ?) on conflict do nothing
                """, input.salt(), input.iterations(), input.verifierIv(), input.verifierCt());
        if (inserted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Vault is already set up.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/vault/entries")
    @Transactional
    public ResponseEntity<SavedEntry> saveEntry(@RequestBody VaultEntryInput input) {
        require(input != null && input.id() != null && input.revision() >= -1
                && validBase64(input.iv(), 32)
                && validBase64(input.ciphertext(), 131072), "Invalid encrypted vault entry.");
        requireVaultInitialized();
        int written;
        if (input.revision() == -1) {
            written = database.update("""
                    insert into remember_vault_entries(id, iv, ciphertext)
                    values (?, ?, ?) on conflict do nothing
                    """, input.id(), input.iv(), input.ciphertext());
        } else {
            written = database.update("""
                    update remember_vault_entries
                    set iv = ?, ciphertext = ?, revision = revision + 1, updated_at = current_timestamp
                    where id = ? and revision = ?
                    """, input.iv(), input.ciphertext(), input.id(), input.revision());
        }
        if (written == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This vault entry changed in another window.");
        }
        Timestamp updatedAt = database.queryForObject(
                "select updated_at from remember_vault_entries where id = ?", Timestamp.class, input.id());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SavedEntry(input.revision() + 1, iso(updatedAt)));
    }

    @PostMapping("/remember/vault/entries/delete")
    @Transactional
    public ResponseEntity<Void> deleteEntry(@RequestBody VaultEntryDelete input) {
        require(input != null && input.id() != null && input.revision() >= 0, "Invalid vault entry.");
        int deleted = database.update(
                "delete from remember_vault_entries where id = ? and revision = ?",
                input.id(), input.revision());
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This vault entry changed in another window.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/remember/vault/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public ResponseEntity<VaultFileMeta> uploadFile(@RequestParam UUID entryId,
                                                    @RequestParam String metaIv,
                                                    @RequestParam String metaCt,
                                                    @RequestParam String fileIv,
                                                    @RequestParam("file") MultipartFile file) throws IOException {
        requireVaultInitialized();
        require(validBase64(metaIv, 32) && validBase64(metaCt, 8192) && validBase64(fileIv, 32),
                "Invalid encrypted file metadata.");
        require(file != null && !file.isEmpty(), "Choose a non-empty file to encrypt and store.");
        require(file.getSize() <= MAX_FILE_BYTES, "Encrypted files must be 10 MB or smaller.");
        Long entryExists = database.queryForObject(
                "select count(*) from remember_vault_entries where id = ?", Long.class, entryId);
        if (entryExists == null || entryExists == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vault entry was not found.");
        }
        Long count = database.queryForObject(
                "select count(*) from remember_vault_files where entry_id = ?", Long.class, entryId);
        if (count != null && count >= MAX_FILES_PER_ENTRY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "File limit reached (" + MAX_FILES_PER_ENTRY + " files per vault entry).");
        }
        byte[] bytes = file.getBytes();
        require(bytes.length >= 16 && bytes.length <= MAX_FILE_BYTES, "Invalid encrypted file payload.");
        UUID id = UUID.randomUUID();
        database.update("""
                insert into remember_vault_files(id, entry_id, meta_iv, meta_ct, file_iv, size_bytes, content)
                values (?, ?, ?, ?, ?, ?, ?)
                """, id, entryId, metaIv, metaCt, fileIv, (long) bytes.length, bytes);
        Timestamp createdAt = database.queryForObject(
                "select created_at from remember_vault_files where id = ?", Timestamp.class, id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new VaultFileMeta(id, entryId, metaIv, metaCt, fileIv, bytes.length, iso(createdAt)));
    }

    @PostMapping(value = "/remember/vault/files/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public ResponseEntity<VaultFileMeta> replaceFile(@RequestParam UUID id,
                                                     @RequestParam String metaIv,
                                                     @RequestParam String metaCt,
                                                     @RequestParam String fileIv,
                                                     @RequestParam("file") MultipartFile file) throws IOException {
        requireVaultInitialized();
        require(validBase64(metaIv, 32) && validBase64(metaCt, 8192) && validBase64(fileIv, 32),
                "Invalid encrypted file metadata.");
        require(file != null && !file.isEmpty() && file.getSize() <= MAX_FILE_BYTES,
                "Invalid encrypted file payload.");
        byte[] bytes = file.getBytes();
        require(bytes.length >= 16 && bytes.length <= MAX_FILE_BYTES, "Invalid encrypted file payload.");
        int updated = database.update("""
                update remember_vault_files
                set meta_iv = ?, meta_ct = ?, file_iv = ?, size_bytes = ?, content = ?
                where id = ?
                """, metaIv, metaCt, fileIv, (long) bytes.length, bytes, id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vault file was not found.");
        }
        var row = database.queryForObject("""
                select id, entry_id, meta_iv, meta_ct, file_iv, size_bytes, created_at
                from remember_vault_files where id = ?
                """, (rs, i) -> new VaultFileMeta(
                rs.getObject("id", UUID.class),
                rs.getObject("entry_id", UUID.class),
                rs.getString("meta_iv"),
                rs.getString("meta_ct"),
                rs.getString("file_iv"),
                rs.getLong("size_bytes"),
                iso(rs.getTimestamp("created_at"))), id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(row);
    }

    @GetMapping("/remember/vault/files/download")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> downloadFile(@RequestParam UUID id) {
        var rows = database.query("""
                select content from remember_vault_files where id = ?
                """, (row, index) -> row.getBytes("content"), id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vault file was not found.");
        }
        byte[] content = rows.get(0);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("vault-file.enc").build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(content.length)
                .body(content);
    }

    @PostMapping("/remember/vault/files/delete")
    @Transactional
    public ResponseEntity<Void> deleteFile(@RequestBody VaultFileDelete input) {
        require(input != null && input.id() != null, "Choose a vault file to delete.");
        int deleted = database.update("delete from remember_vault_files where id = ?", input.id());
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vault file was not found.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/vault/rekey")
    @Transactional
    public ResponseEntity<Void> rekey(@RequestBody VaultRekeyInput input) {
        requireVaultInitialized();
        require(input != null && input.config() != null && input.entries() != null, "Invalid re-key request.");
        validateConfig(input.config());
        Long existingCount = database.queryForObject("select count(*) from remember_vault_entries", Long.class);
        if (existingCount == null || existingCount.longValue() != input.entries().size()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Vault entries changed in another window. Reload and try again.");
        }
        for (VaultEntryInput entry : input.entries()) {
            require(entry != null && entry.id() != null && entry.revision() >= 0
                    && validBase64(entry.iv(), 32)
                    && validBase64(entry.ciphertext(), 131072), "Invalid encrypted vault entry.");
            int updated = database.update("""
                    update remember_vault_entries
                    set iv = ?, ciphertext = ?, revision = revision + 1, updated_at = current_timestamp
                    where id = ? and revision = ?
                    """, entry.iv(), entry.ciphertext(), entry.id(), entry.revision());
            if (updated == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Vault entries changed in another window. Reload and try again.");
            }
        }
        database.update("""
                update remember_vault_config
                set salt = ?, iterations = ?, verifier_iv = ?, verifier_ct = ?, updated_at = current_timestamp
                where id = 1
                """, input.config().salt(), input.config().iterations(),
                input.config().verifierIv(), input.config().verifierCt());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/vault/reset")
    @Transactional
    public ResponseEntity<Void> reset() {
        database.update("delete from remember_vault_files");
        database.update("delete from remember_vault_entries");
        database.update("delete from remember_vault_config");
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of("message", Objects.requireNonNullElse(exception.getReason(), "Request failed.")));
    }

    private void requireVaultInitialized() {
        Long configCount = database.queryForObject("select count(*) from remember_vault_config where id = 1", Long.class);
        if (configCount == null || configCount == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Set up the vault first.");
        }
    }

    private static void validateConfig(VaultConfig input) {
        require(input != null && validBase64(input.salt(), 64)
                && input.iterations() >= 100_000 && input.iterations() <= 2_000_000
                && validBase64(input.verifierIv(), 32)
                && validBase64(input.verifierCt(), 2048), "Invalid vault configuration.");
    }

    private static boolean validBase64(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength && BASE64.matcher(value).matches();
    }

    private static String iso(Timestamp value) {
        return value == null ? null : value.toInstant().toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    @PostMapping("/remember/vault/entries/pin")
    @Transactional
    public ResponseEntity<Void> pinEntry(@RequestBody VaultEntryPin input) {
        require(input != null && input.id() != null, "Invalid vault entry.");
        requireVaultInitialized();
        int updated = database.update("""
                update remember_vault_entries
                set pinned = ?
                where id = ?
                """, input.pinned(), input.id());
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vault entry not found.");
        }
        return ResponseEntity.noContent().build();
    }

    public record VaultConfig(String salt, int iterations, String verifierIv, String verifierCt) {}
    public record VaultEntry(UUID id, String iv, String ciphertext, long revision, boolean pinned, String createdAt, String updatedAt) {}
    public record VaultFileMeta(UUID id, UUID entryId, String metaIv, String metaCt, String fileIv,
                                long sizeBytes, String createdAt) {}
    public record VaultState(boolean initialized, VaultConfig config, List<VaultEntry> entries,
                             List<VaultFileMeta> files) {}
    public record VaultEntryInput(UUID id, String iv, String ciphertext, long revision) {}
    public record VaultEntryPin(UUID id, boolean pinned) {}
    public record VaultEntryDelete(UUID id, long revision) {}
    public record VaultFileDelete(UUID id) {}
    public record VaultRekeyInput(VaultConfig config, List<VaultEntryInput> entries) {}
    public record SavedEntry(long revision, String updatedAt) {}
}
