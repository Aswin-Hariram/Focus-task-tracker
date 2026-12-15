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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
    private final FocusStorage storage;

    private final AttachmentService attachments;
    private final ReferenceLinkRepository links;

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
        Path location = storage.location();
        return location == null ? "" : location.toString();
    }

    @ModelAttribute("focusWorkspaceFolder")
    public String workspaceFolder(HttpServletRequest request) throws IOException {
        if (!request.getRequestURI().equals(request.getContextPath() + "/settings")) return "";
        Path location = storage.location();
        return location == null ? "" : storage.workspaceFolder(location).toString();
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

    @ModelAttribute("folderPathExample")
    public String folderPathExample() {
        return isWindows() ? "Full path (e.g. C:\\Users\\name\\Documents)" : "Full path to an existing folder";
    }

    @PostMapping("/settings/storage")
    public String select(@RequestParam String folder, HttpServletRequest request, RedirectAttributes redirect) {
        requireLocal(request);
        try {
            Path previous = storage.location();
            Path base = storage.resolveBaseLocation(Path.of(folder.strip()));
            storage.select(base);
            boolean moved = previous != null && previous.isAbsolute() && Files.isDirectory(previous)
                    && !base.toRealPath().equals(previous.toRealPath());
            redirect.addFlashAttribute("success", moved
                    ? "Workspace files moved to the new location."
                    : "Focus storage folder saved.");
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
    public ResponseEntity<Void> openWorkspaceFolder(HttpServletRequest request) throws IOException {
        requireLocal(request);
        storage.syncAll();
        Path location = storage.location();
        if (location == null) {
            return ResponseEntity.notFound().build();
        }
        Path folder = storage.workspaceFolder(location);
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
        return ResponseEntity.noContent().build();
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
        if (isWindows()) return !GraphicsEnvironment.isHeadless();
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
