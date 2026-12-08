package com.productivity.settingsbackup.controller;

import com.productivity.core.port.ExportArchivePort;
import com.productivity.framework.port.TaskSpreadsheetPort;
import com.productivity.settingsbackup.service.BackupService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/settings/data")
public class DataManagementController {
    private static final Logger LOG = LoggerFactory.getLogger(DataManagementController.class);
    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final BackupService backups;
    private final TaskSpreadsheetPort spreadsheets;
    private final ExportArchivePort exportArchive;

    public DataManagementController(BackupService backups) {
        this(backups, null, null);
    }

    @Autowired
    public DataManagementController(
            BackupService backups,
            @Autowired(required = false) TaskSpreadsheetPort spreadsheets,
            @Autowired(required = false) ExportArchivePort exportArchive) {
        this.backups = backups;
        this.spreadsheets = spreadsheets;
        this.exportArchive = exportArchive;
    }

    @GetMapping("/backup")
    public void backup(HttpServletResponse response) throws IOException {
        String filename = "focus-backup-" + LocalDate.now() + ".zip";
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString());
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate");
        try {
            backups.createBackup(response.getOutputStream());
        } catch (BackupService.BackupEntryLimitException ex) {
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, null);
            response.setStatus(HttpServletResponse.SC_CONFLICT);
            response.setContentType("text/plain;charset=UTF-8");
            response.getOutputStream().write(ex.getMessage().getBytes(StandardCharsets.UTF_8));
        }
    }

    @GetMapping(value = "/tasks.csv", produces = "text/csv")
    public ResponseEntity<byte[]> allTasksCsv() {
        return downloadSpreadsheet("focus-tasks.csv", spreadsheets.allTasksCsv(), CSV);
    }

    @GetMapping(value = "/tasks.xlsx", produces = XLSX)
    public ResponseEntity<byte[]> allTasksExcel() throws IOException {
        return downloadSpreadsheet("focus-tasks.xlsx", spreadsheets.allTasksXlsx(), MediaType.parseMediaType(XLSX));
    }

    @PostMapping("/restore")
    public String restore(@RequestParam("backup") MultipartFile backup, @RequestParam(required = false) String folder,
                          HttpServletRequest request, RedirectAttributes redirect) {
        try {
            if (folder != null) FocusStorageController.requireLocal(request);
            if (folder != null && folder.isBlank()) throw new IllegalArgumentException("Choose a restore folder.");
            BackupService.RestoreResult result = folder == null ? backups.restore(backup)
                    : backups.restore(backup, java.nio.file.Path.of(folder.strip()));
            request.setAttribute("fullAccountRestored", result.fullAccount());
            redirect.addFlashAttribute("success", "Backup restored: " + result.tasks() + " tasks, "
                    + result.progressUpdates() + " progress updates, and " + result.attachments() + " attachments");
        } catch (IOException | IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:/settings";
    }

    @PostMapping("/reset")
    public String reset(@RequestParam(defaultValue = "false") boolean confirmed, RedirectAttributes redirect) {
        if (!confirmed) {
            redirect.addFlashAttribute("error", "Confirm the reset in Settings to continue.");
            return "redirect:/settings";
        }
        try {
            backups.resetWorkspace();
            redirect.addFlashAttribute("success", "App reset. Your workspace is ready for a fresh start.");
            redirect.addFlashAttribute("workspaceReset", true);
        } catch (UncheckedIOException ex) {
            redirect.addFlashAttribute("error", "Workspace data was cleared, but some uploaded files could not be removed.");
            redirect.addFlashAttribute("workspaceReset", true);
        } catch (IOException ex) {
            redirect.addFlashAttribute("error", "Could not access uploaded files. The app was not reset.");
        }
        return "redirect:/settings";
    }

    private ResponseEntity<byte[]> downloadSpreadsheet(String filename, byte[] content, MediaType type) {
        if (exportArchive != null) {
            try {
                exportArchive.saveExport(filename, content);
            } catch (IOException ex) {
                LOG.warn("Could not save local export {}", filename, ex);
            }
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .body(content);
    }
}
