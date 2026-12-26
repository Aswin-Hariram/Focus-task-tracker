package com.productivity.settingsbackup.controller;

import com.productivity.attachment.entity.Attachment;
import com.productivity.attachment.entity.ReferenceLink;
import com.productivity.attachment.repository.ReferenceLinkRepository;
import com.productivity.attachment.service.AttachmentService;
import com.productivity.settingsbackup.service.FocusStorage;
import jakarta.servlet.http.HttpServletRequest;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@ControllerAdvice(assignableTypes = SettingsController.class)
public class FocusStorageController {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(FocusStorageController.class);
    private static final Set<String> ALLOWED_SECTIONS = Set.of(
            "Tasks", "Exports", "Exports/Tasks", "Exports/Analytics", "Remember", "Trash");
    private final FocusStorage storage;

    private final AttachmentService attachments;
    private final ReferenceLinkRepository links;
    @Autowired(required = false)
    private JdbcTemplate jdbc;

    public FocusStorageController(FocusStorage storage, AttachmentService attachments, ReferenceLinkRepository links) {
        this.storage = storage;
        this.attachments = attachments;
        this.links = links;
    }

    @GetMapping("/tasks/{id}/storage-materials")
    @ResponseBody
    public ResponseEntity<Map<String, List<Long>>> materials(@PathVariable Long id) throws IOException {
        if (storage.location() == null) return ResponseEntity.noContent().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of(
                "files", attachments.allFilesForTask(id).stream().map(Attachment::getId).toList(),
                "links", links.findByTaskIdOrderByCreatedAtDesc(id).stream().map(ReferenceLink::getId).toList()));
    }

    @ModelAttribute("focusLocation")
    public String focusLocation(HttpServletRequest request) throws IOException {
        if (!request.getRequestURI().equals(request.getContextPath() + "/settings")) return "";
        if (!isLocal(request)) return "";
        Path location = settingsLocation(request);
        return location == null ? "" : location.toString();
    }

    @ModelAttribute("focusWorkspaceFolder")
    public String workspaceFolder(HttpServletRequest request) throws IOException {
        if (!request.getRequestURI().equals(request.getContextPath() + "/settings")) return "";
        Path location = settingsLocation(request);
        return location == null ? "" : storage.workspaceFolder(location).toString();
    }

    private Path settingsLocation(HttpServletRequest request) throws IOException {
        if (isLocal(request) && request.getAttribute("focusStorageDefaultChecked") == null) {
            request.setAttribute("focusStorageDefaultChecked", true);
            try {
                storage.moveLegacyDefault();
            } catch (IOException ex) {
                LOG.warn("Could not move the legacy Focus workspace: {}", ex.getMessage());
            }
        }
        return storage.location();
    }

    @ModelAttribute("focusWindowsBackupFolder")
    public String windowsBackupFolder(HttpServletRequest request) {
        if (!request.getRequestURI().equals(request.getContextPath() + "/settings") || !isLocal(request)) return "";
        try {
            Path folder = storage.windowsBackupFolder();
            return folder == null ? "" : folder.toString();
        } catch (IOException ex) {
            LOG.warn("Could not resolve the Windows backup folder: {}", ex.getMessage());
            return "";
        }
    }

    @ModelAttribute("focusWorkspaceSuffix")
    public String workspaceFolderSuffix(HttpServletRequest request) {
        if (!request.getRequestURI().equals(request.getContextPath() + "/settings")) return "";
        return storage.workspaceFolderSuffix();
    }

    @ModelAttribute("localStorageAccess")
    public boolean localStorageAccess(HttpServletRequest request) {
        return isLocal(request);
    }

    @ModelAttribute("windowsServiceStorage")
    public boolean windowsServiceStorage() {
        return isWindows() && FocusStorage.isWindowsService();
    }

    @ModelAttribute("folderPathExample")
    public String folderPathExample() {
        return isWindows() ? "Full path (e.g. C:\\Users\\name\\Documents)" : "Full path to an existing folder";
    }

    @PostMapping("/settings/storage")
    public String select(@RequestParam String folder, HttpServletRequest request, RedirectAttributes redirect) {
        requireLocal(request);
        Path base = null;
        try {
            Path previous = storage.location();
            base = storage.resolveBaseLocation(Path.of(folder.strip()));
            if (isWindows() && FocusStorage.isWindowsService() && !Files.isDirectory(base) && !Files.notExists(base)) {
                throw new AccessDeniedException(base.toString());
            }
            storage.select(base);
            boolean moved = previous != null && previous.isAbsolute() && Files.isDirectory(previous)
                    && !base.toRealPath().equals(previous.toRealPath());
            redirect.addFlashAttribute("success", moved
                    ? "Workspace files moved to the new location."
                    : "Focus storage folder saved.");
        } catch (AccessDeniedException ex) {
            String message = "Focus does not have permission to access this folder.";
            if (isWindows() && FocusStorage.isWindowsService()) {
                String path = base == null ? "<folder>" : base.toString();
                String replaceNote = base == null ? " (replace <folder> with the local path)" : "";
                message = "Focus runs as a Windows service and cannot request folder permissions in a pop-up. "
                        + "Run focus.bat install -WorkspaceDocuments \"" + path + "\" as administrator"
                        + replaceNote + ", then run focus.bat refresh and save this folder again.";
            }
            redirect.addFlashAttribute("error", message);
        } catch (IOException | IllegalArgumentException ex) {
            redirect.addFlashAttribute("error", "Could not save Focus storage. " + ex.getMessage());
        }
        return "redirect:/settings";
    }

    @PostMapping("/settings/storage/reset")
    public String resetFolder(HttpServletRequest request, RedirectAttributes redirect) {
        requireLocal(request);
        try {
            storage.resetToDefault();
            redirect.addFlashAttribute("success", "Workspace folder reset to default location.");
        } catch (IOException | IllegalArgumentException | IllegalStateException ex) {
            redirect.addFlashAttribute("error", "Could not reset workspace folder. " + ex.getMessage());
        }
        return "redirect:/settings";
    }

    @PostMapping("/settings/storage/open")
    @ResponseBody
    public ResponseEntity<Void> openWorkspaceFolder(
            @RequestParam(required = false) String section,
            HttpServletRequest request) throws IOException {
        requireLocal(request);
        storage.syncAll();
        Path location = storage.location();
        if (location == null) {
            return ResponseEntity.notFound().build();
        }
        Path folder = storage.workspaceFolder(location);
        if (section != null && !section.isBlank()) {
            String trimmed = section.strip();
            if (!ALLOWED_SECTIONS.contains(trimmed)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown workspace section.");
            }
            Path target = folder.resolve(trimmed).normalize();
            if (!target.startsWith(folder)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid workspace section.");
            }
            Files.createDirectories(target);
            folder = target;
        }
        openFolderInOs(folder);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/tasks/{taskId}/attachments/{attachmentId}/reveal")
    @ResponseBody
    public ResponseEntity<Void> revealTaskAttachment(@PathVariable Long taskId,
                                                     @PathVariable Long attachmentId,
                                                     HttpServletRequest request) throws IOException {
        requireLocal(request);
        Attachment attachment = attachments.get(attachmentId);
        if (!taskId.equals(attachment.getTaskId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Attachment does not belong to this task.");
        }
        Path file = storage.attachmentPath(taskId, attachment.getStoredName());
        if (file == null) {
            storage.sync(taskId);
            file = storage.attachmentPath(taskId, attachment.getStoredName());
        }
        if (file == null || !Files.exists(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Synced file was not found in the workspace folder.");
        }
        revealFileInOs(file);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/trash/{taskId}/files/{fileId}/reveal")
    @ResponseBody
    public ResponseEntity<Void> revealTrashFile(@PathVariable Long taskId,
                                                @PathVariable Long fileId,
                                                HttpServletRequest request) throws IOException {
        requireLocal(request);
        Attachment attachment = attachments.get(fileId);
        if (!taskId.equals(attachment.getTaskId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Attachment does not belong to this task.");
        }
        Path file = storage.attachmentPath(taskId, attachment.getStoredName());
        if (file == null || !Files.exists(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Archived file was not found in the Trash folder.");
        }
        revealFileInOs(file);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/remember/attachments/reveal")
    @ResponseBody
    public ResponseEntity<Void> revealRememberAttachment(@RequestParam UUID id,
                                                         HttpServletRequest request) throws IOException {
        requireLocal(request);
        if (jdbc == null) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED);
        }
        var rows = jdbc.query("""
                select file_name, content
                from remember_attachments
                where id = ?
                """, (rs, idx) -> Map.entry(
                rs.getString("file_name"),
                rs.getBytes("content")), id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment was not found.");
        }
        Path file = storage.stageRememberAttachment(id, rows.get(0).getKey(), rows.get(0).getValue());
        revealFileInOs(file);
        return ResponseEntity.noContent().build();
    }

    private static void openFolderInOs(Path folder) throws IOException {
        if (isWindows() && FocusStorage.isWindowsService()) {
            openInWindowsSession(folder);
            return;
        }
        List<String> command;
        if (isMac()) {
            command = List.of("/usr/bin/open", folder.toString());
        } else if (isWindows()) {
            command = List.of("explorer.exe", folder.toString());
        } else {
            Path xdgOpen = findBinary("xdg-open");
            if (xdgOpen == null) {
                throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED);
            }
            command = List.of(xdgOpen.toString(), folder.toString());
        }
        new ProcessBuilder(command).start();
    }

    private static void revealFileInOs(Path file) throws IOException {
        Path normalized = file.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (isWindows() && FocusStorage.isWindowsService()) {
            openInWindowsSession(parent != null ? parent : normalized);
            return;
        }
        List<String> command;
        if (isMac()) {
            command = List.of("/usr/bin/open", "-R", normalized.toString());
        } else if (isWindows()) {
            command = List.of("explorer.exe", "/select," + normalized);
        } else {
            Path xdgOpen = findBinary("xdg-open");
            if (xdgOpen == null) {
                throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED);
            }
            command = List.of(xdgOpen.toString(), parent != null ? parent.toString() : normalized.toString());
        }
        new ProcessBuilder(command).start();
    }

    private static void openInWindowsSession(Path folder) throws IOException {
        String argument = Base64.getEncoder().encodeToString(folder.toString().getBytes(StandardCharsets.UTF_8));
        String script = """
                $ErrorActionPreference = 'Stop'
                $scheduler = New-Object -ComObject 'Schedule.Service'
                $scheduler.Connect()
                $task = $scheduler.GetFolder('\\').GetTask('FocusTracker-OpenWorkspace')
                if (-not $task.Run('%s')) { exit 1 }
                """.formatted(argument);
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        Path powershell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        Process process = new ProcessBuilder(powershell.toString(), "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            if (process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0) return;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "File Explorer could not start in the signed-in Windows session.");
    }

    @PostMapping("/settings/storage/browse")
    @ResponseBody
    public Map<String, String> browse(HttpServletRequest request) throws IOException, InterruptedException {
        requireLocal(request);
        if (!supportsFolderPicker()) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED);
        }
        return Map.of("folder", browseLocalFolder());
    }

    @ModelAttribute("nativeFolderPicker")
    public boolean nativeFolderPicker() { return supportsFolderPicker(); }

    public static boolean supportsFolderPicker() {
        if (isMac()) return Files.isExecutable(Path.of("/usr/bin/osascript"));
        if (isWindows()) return !FocusStorage.isWindowsService() && !GraphicsEnvironment.isHeadless();
        return findLinuxPickerCommand() != null;
    }

    public static String browseLocalFolder() throws IOException, InterruptedException {
        List<String> command;
        if (isMac()) {
            command = List.of("/usr/bin/osascript", "-e",
                    "POSIX path of (choose folder with prompt \"Select where Focus will store task files\")");
        } else if (isWindows()) {
            command = List.of("powershell.exe", "-NoProfile", "-STA", "-Command",
                    "Add-Type -AssemblyName System.Windows.Forms; "
                    + "$d = New-Object System.Windows.Forms.FolderBrowserDialog; "
                    + "$d.Description = 'Select where Focus will store task files'; "
                    + "$d.ShowNewFolderButton = $true; "
                    + "if ($d.ShowDialog() -eq 'OK') { Write-Output $d.SelectedPath }");
        } else {
            command = findLinuxPickerCommand();
            if (command == null) return "";
        }
        Process picker = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var output = picker.getInputStream()) {
            boolean finished = picker.waitFor(60, TimeUnit.SECONDS);
            if (!finished) {
                picker.destroyForcibly();
                return "";
            }
            String path = new String(output.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
            return picker.exitValue() == 0 ? path : "";
        } finally {
            picker.destroy();
        }
    }

    private static List<String> findLinuxPickerCommand() {
        String display = System.getenv("DISPLAY");
        String wayland = System.getenv("WAYLAND_DISPLAY");
        if ((display == null || display.isBlank()) && (wayland == null || wayland.isBlank())) {
            return null;
        }
        Path zenity = findBinary("zenity");
        if (zenity != null) {
            return List.of(zenity.toString(), "--file-selection", "--directory",
                    "--title=Select where Focus will store task files");
        }
        Path kdialog = findBinary("kdialog");
        if (kdialog != null) {
            return List.of(kdialog.toString(), "--getexistingdirectory", System.getProperty("user.home", "."));
        }
        return null;
    }

    private static Path findBinary(String name) {
        for (String dir : List.of("/usr/bin", "/bin", "/usr/local/bin")) {
            Path candidate = Path.of(dir, name);
            if (Files.isExecutable(candidate)) return candidate;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                if (dir.isBlank()) continue;
                Path candidate = Path.of(dir, name);
                if (Files.isExecutable(candidate)) return candidate;
            }
        }
        return null;
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isLocal(HttpServletRequest request) {
        String host = request.getServerName();
        if (!("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "[::1]".equals(host) || "::1".equals(host))) {
            return false;
        }
        try {
            return InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
        } catch (IOException ignored) {
            return false;
        }
    }

    public static void requireLocal(HttpServletRequest request) {
        if (!isLocal(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
