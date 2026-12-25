package com.productivity.remember.controller;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
 * File attachments for Remember items, stored in PostgreSQL so workspace backups
 * and cascade deletes stay consistent.
 */
@Controller
public class RememberAttachmentController {
    private static final long MAX_FILE_BYTES = 10L * 1024L * 1024L;
    private static final int MAX_FILES_PER_ITEM = 25;
    private final JdbcTemplate database;

    public RememberAttachmentController(JdbcTemplate database) {
        this.database = database;
    }

    @GetMapping("/remember/attachments")
    @Transactional(readOnly = true)
    public ResponseEntity<List<AttachmentMeta>> list(@RequestParam UUID itemId) {
        var rows = database.query("""
                select id, item_id, file_name, content_type, size_bytes, created_at
                from remember_attachments
                where item_id = ?
                order by created_at desc, id
                """, (row, index) -> new AttachmentMeta(
                row.getObject("id", UUID.class),
                row.getObject("item_id", UUID.class),
                row.getString("file_name"),
                row.getString("content_type"),
                row.getLong("size_bytes"),
                iso(row.getTimestamp("created_at"))), itemId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }

    @PostMapping(value = "/remember/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public ResponseEntity<AttachmentMeta> upload(@RequestParam UUID itemId,
                                                 @RequestParam("file") MultipartFile file) throws IOException {
        require(file != null && !file.isEmpty(), "Choose a non-empty file to upload.");
        require(file.getSize() <= MAX_FILE_BYTES, "Files must be 10 MB or smaller.");
        Long itemExists = database.queryForObject("select count(*) from remember_items where id = ?",
                Long.class, itemId);
        if (itemExists == null || itemExists == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Save the item before attaching files.");
        }
        Long count = database.queryForObject("select count(*) from remember_attachments where item_id = ?",
                Long.class, itemId);
        if (count != null && count >= MAX_FILES_PER_ITEM) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Attachment limit reached (" + MAX_FILES_PER_ITEM + " files per item).");
        }
        String fileName = sanitizeFileName(file.getOriginalFilename());
        String contentType = sanitizeContentType(file.getContentType());
        byte[] bytes = file.getBytes();
        require(bytes.length > 0 && bytes.length <= MAX_FILE_BYTES, "Files must be 10 MB or smaller.");
        UUID id = UUID.randomUUID();
        database.update("""
                insert into remember_attachments(id, item_id, file_name, content_type, size_bytes, content)
                values (?, ?, ?, ?, ?, ?)
                """, id, itemId, fileName, contentType, (long) bytes.length, bytes);
        Timestamp createdAt = database.queryForObject(
                "select created_at from remember_attachments where id = ?", Timestamp.class, id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AttachmentMeta(id, itemId, fileName, contentType, bytes.length, iso(createdAt)));
    }

    @GetMapping("/remember/attachments/download")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> download(@RequestParam UUID id) {
        var rows = database.query("""
                select file_name, content_type, content
                from remember_attachments
                where id = ?
                """, (row, index) -> new AttachmentData(
                row.getString("file_name"),
                row.getString("content_type"),
                row.getBytes("content")), id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment was not found.");
        }
        AttachmentData data = rows.get(0);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(data.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(data.content().length)
                .body(data.content());
    }

    @PostMapping("/remember/attachments/delete")
    @Transactional
    public ResponseEntity<Void> delete(@RequestBody AttachmentDelete input) {
        require(input != null && input.id() != null, "Choose an attachment to delete.");
        int deleted = database.update("delete from remember_attachments where id = ?", input.id());
        if (deleted == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment was not found.");
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of("message", Objects.requireNonNullElse(exception.getReason(), "Request failed.")));
    }

    private static String sanitizeFileName(String raw) {
        String base = raw == null ? "file" : raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[\\p{Cntrl}]", "").strip();
        if (base.isEmpty()) base = "file";
        return base.length() > 255 ? base.substring(base.length() - 255) : base;
    }

    private static String sanitizeContentType(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 120 || raw.indexOf('\r') >= 0 || raw.indexOf('\n') >= 0) {
            return MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        return raw.strip();
    }

    private static String iso(Timestamp value) {
        return value == null ? null : value.toInstant().toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    public record AttachmentMeta(UUID id, UUID itemId, String fileName, String contentType,
                                 long sizeBytes, String createdAt) {}
    private record AttachmentData(String fileName, String contentType, byte[] content) {}
    public record AttachmentDelete(UUID id) {}
}
