package com.productivity.app.web;

import com.productivity.app.service.Accounts;
import com.productivity.core.security.Workspace;
import com.productivity.framework.security.JwtService;
import com.productivity.framework.security.WorkspaceAccess;
import com.productivity.settingsbackup.controller.FocusStorageController;
import com.productivity.settingsbackup.service.BackupService;
import com.productivity.settingsbackup.service.FocusStorage;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class AuthController {
    private final Accounts accounts;
    private final JwtService jwtService;
    private final BackupService backups;
    private final FocusStorage storage;

    public AuthController(Accounts accounts, JwtService jwtService) {
        this(accounts, jwtService, null, null);
    }

    @Autowired
    public AuthController(Accounts accounts, JwtService jwtService,
                          @Autowired(required = false) BackupService backups,
                          @Autowired(required = false) FocusStorage storage) {
        this.accounts = accounts;
        this.jwtService = jwtService;
        this.backups = backups;
        this.storage = storage;
    }

    @GetMapping("/login")
    public String login(Model model) {
        model.addAttribute("register", false);
        model.addAttribute("restoreAccount", false);
        return "auth";
    }

    @GetMapping("/register")
    public String register(Model model) {
        model.addAttribute("register", true);
        model.addAttribute("restoreAccount", false);
        return "auth";
    }

    @GetMapping("/restore-account")
    public String restoreAccount(HttpServletRequest request, Model model) {
        model.addAttribute("register", false);
        model.addAttribute("restoreAccount", true);
        boolean local = FocusStorageController.isLocal(request);
        model.addAttribute("localStorageAccess", local);
        model.addAttribute("nativeFolderPicker", local && FocusStorageController.supportsFolderPicker());
        model.addAttribute("folderPathExample", System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "Full path (e.g. C:\\Users\\name\\Documents)" : "Full path to an existing folder");
        if (local && !model.containsAttribute("folder")) {
            String defaultFolder = "";
            if (storage != null) {
                try {
                    Path loc = storage.location();
                    if (loc != null) defaultFolder = loc.toString();
                } catch (IOException ignored) {
                    // Leave empty for user entry.
                }
            }
            model.addAttribute("folder", defaultFolder);
        }
        return "auth";
    }

    @PostMapping("/restore-account/browse")
    @ResponseBody
    public Map<String, String> browseRestoreFolder(HttpServletRequest request) throws IOException, InterruptedException {
        FocusStorageController.requireLocal(request);
        if (!FocusStorageController.supportsFolderPicker()) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED);
        }
        return Map.of("folder", FocusStorageController.browseLocalFolder());
    }

    @PostMapping("/restore-account/users")
    @ResponseBody
    public org.springframework.http.ResponseEntity<?> backupUsers(@RequestParam("backup") MultipartFile backup) {
        try {
            return org.springframework.http.ResponseEntity.ok(backups.inspectBackupUsers(backup));
        } catch (IOException | IllegalArgumentException ex) {
            return org.springframework.http.ResponseEntity.badRequest().body(Map.of("error", "Could not read accounts from this Focus backup."));
        }
    }

    @PostMapping("/restore-account/check")
    @ResponseBody
    public org.springframework.http.ResponseEntity<?> checkRestoreAccount(
            @RequestParam String email,
            @RequestParam(required = false) String password) {
        String normalized = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > 254 || !normalized.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            return org.springframework.http.ResponseEntity.badRequest()
                    .body(Map.of("error", "Enter a valid email address."));
        }
        UUID existingId = accounts.findIdByEmail(normalized);
        if (existingId == null) {
            return org.springframework.http.ResponseEntity.ok(Map.of("registered", false));
        }
        UUID authId = (password != null && !password.isEmpty() && password.length() <= 256)
                ? accounts.authenticate(normalized, password)
                : null;
        if (!existingId.equals(authId)) {
            return org.springframework.http.ResponseEntity.ok(Map.of(
                    "registered", true,
                    "passwordValid", false,
                    "error", "This email is already registered. Enter its current password to replace its contents."));
        }
        return org.springframework.http.ResponseEntity.ok(Map.of(
                "registered", true,
                "passwordValid", true,
                "email", normalized));
    }

    @PostMapping("/restore-account")
    public String restoreFromBackup(@RequestParam("backup") MultipartFile backup,
                                    @RequestParam String email,
                                    @RequestParam(required = false) String password,
                                    @RequestParam(required = false) String fullName,
                                    @RequestParam(required = false) String folder,
                                    @RequestParam(defaultValue = "false") boolean replaceExisting,
                                    HttpServletRequest request,
                                    HttpServletResponse response,
                                    Model model) {
        model.addAttribute("email", email);
        model.addAttribute("fullName", fullName);
        if (folder != null) model.addAttribute("folder", folder);
        try {
            if (backups == null) {
                throw new IllegalStateException("Backup restore is unavailable.");
            }
            if (folder != null) FocusStorageController.requireLocal(request);
            if (folder != null && folder.isBlank()) throw new IllegalArgumentException("Choose a restore folder.");
            Path destination = folder == null ? null : Path.of(folder.strip());

            boolean remoteWithoutPassword = !FocusStorageController.isLocal(request)
                    && (password == null || password.isBlank())
                    && !backups.inspectBackupUsers(backup).isEmpty();
            BackupService.ProvisionedAccount provisioned = backups.prepareAccountForRestore(
                    backup, email, password, fullName, destination, replaceExisting);
            UUID previous = Workspace.current();
            Workspace.enter(provisioned.id());
            try {
                if (destination == null) backups.restore(backup);
                else backups.restore(backup, destination);
            } catch (Exception ex) {
                Workspace.leave();
                if (provisioned.created()) {
                    accounts.delete(provisioned.id());
                }
                throw ex;
            } finally {
                if (previous != null) Workspace.enter(previous);
                else Workspace.leave();
            }
            if (remoteWithoutPassword && provisioned.created()) {
                accounts.prepare(provisioned.id());
                return "redirect:/login";
            }
            return startSession(provisioned.id(), provisioned.fullName(), request, response);
        } catch (IOException | IllegalArgumentException | IllegalStateException | DuplicateKeyException ex) {
            model.addAttribute("authError", ex.getMessage());
            return restoreAccount(request, model);
        }
    }

    @PostMapping("/register")
    public String create(@RequestParam String fullName, @RequestParam String email, @RequestParam String password,
                         @RequestParam String confirmPassword, HttpServletRequest request,
                         HttpServletResponse response, Model model) {
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        model.addAttribute("email", email);
        model.addAttribute("fullName", fullName);
        String error;
        if (fullName.isBlank() || fullName.strip().length() > 120) error = "Enter your full name (up to 120 characters).";
        else if (normalized.length() > 254 || !normalized.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) error = "Enter a valid email address.";
        else if (password.length() < 8 || password.length() > 256 || password.chars().noneMatch(c -> c >= 'A' && c <= 'Z')
                || password.chars().noneMatch(c -> c >= '0' && c <= '9')) error = "Use 8–256 characters, including an uppercase letter and a number.";
        else if (!password.equals(confirmPassword)) error = "The passwords must match.";
        else {
            try {
                String cleanName = fullName.strip();
                return startSession(accounts.create(cleanName, normalized, password), cleanName, request, response);
            } catch (DuplicateKeyException ex) {
                error = "This email is already registered. Sign in to continue.";
            }
        }
        model.addAttribute("authError", error);
        return register(model);
    }

    @PostMapping("/login")
    public String signIn(@RequestParam String email, @RequestParam String password,
                         HttpServletRequest request, HttpServletResponse response, Model model) {
        UUID id = password.length() > 256 ? null : accounts.authenticate(email.strip().toLowerCase(Locale.ROOT), password);
        if (id != null) return startSession(id, accounts.fullName(id), request, response);
        model.addAttribute("email", email);
        model.addAttribute("authError", "The email or password is incorrect.");
        return login(model);
    }

    private String startSession(UUID id, String fullName, HttpServletRequest request, HttpServletResponse response) {
        accounts.prepare(id);
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        String token = jwtService.issue(id, fullName);
        WorkspaceAccess.writeJwtCookie(request, response, token, jwtService.getExpirationSeconds(), jwtService.isCookieSecure());
        return "redirect:/";
    }

    @PostMapping("/logout")
    public String logout(HttpServletRequest request, HttpServletResponse response) {
        jwtService.revoke(WorkspaceAccess.resolveToken(request));
        WorkspaceAccess.clearJwtCookie(request, response, jwtService.isCookieSecure());
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        return "redirect:/login";
    }
}
