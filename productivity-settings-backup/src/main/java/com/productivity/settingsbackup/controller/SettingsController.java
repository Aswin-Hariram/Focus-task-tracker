package com.productivity.settingsbackup.controller;

import com.productivity.settingsbackup.service.FocusStorage;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class SettingsController {
    private static final Logger log = LoggerFactory.getLogger(SettingsController.class);
    private final String focusVersion;

    public SettingsController(Optional<BuildProperties> build) {
        this.focusVersion = build.map(BuildProperties::getVersion).orElse("Unavailable");
    }

    @GetMapping("/settings")
    public String settings(Model model, HttpServletRequest request) {
        model.addAttribute("pageTitle", "Settings");
        model.addAttribute("focusVersion", focusVersion);
        model.addAttribute("supportsFolderPicker", FocusStorageController.supportsFolderPicker());
        model.addAttribute("focusUpdateSupported", FocusStorageController.isLocal(request)
                && updateCommand(findProjectRoot()) != null);
        model.addAttribute("focusUpdateNeedsDesktop", isWindowsService());
        model.addAttribute("focusUpdateAvailable", focusUpdateAvailable());
        return "settings";
    }

    @PostMapping("/settings/update")
    public String update(HttpServletRequest request, RedirectAttributes redirect) {
        FocusStorageController.requireLocal(request);
        Path project = findProjectRoot();
        List<String> command = updateCommand(project);
        if (command == null) {
            redirect.addFlashAttribute("error", "Automatic updates are unavailable from this installation.");
            return "redirect:/settings";
        }
        try {
            Path updateLog = Files.createTempFile("focus-update-", ".log");
            Process updater = new ProcessBuilder(command)
                    .directory(project.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(updateLog.toFile())
                    .start();
            log.info("Focus updater output is recorded in {}", updateLog);
            boolean desktopUpdate = isWindowsService();
            if (updater.waitFor(desktopUpdate ? 3000 : 750, TimeUnit.MILLISECONDS) && updater.exitValue() != 0) {
                if (desktopUpdate) {
                    redirect.addFlashAttribute("error", "Could not open the updater in your Windows session. "
                            + "Sign in to the Windows desktop and run focus.bat update from the Focus folder once.");
                    return "redirect:/settings";
                }
                redirect.addFlashAttribute("error", "The Focus updater exited with code " + updater.exitValue()
                        + ". See the update log at " + updateLog + ".");
                return "redirect:/settings";
            }
            updater.onExit().thenAccept(process -> {
                if (process.exitValue() != 0) {
                    log.warn("Focus updater exited with code {}. See {}", process.exitValue(), updateLog);
                }
            });
            redirect.addFlashAttribute("success", desktopUpdate
                    ? "Update requested. Check your Windows desktop for the administrator prompt."
                    : "Focus update started. The application will restart when it is ready.");
        } catch (IOException ex) {
            log.warn("Could not launch Focus updater", ex);
            redirect.addFlashAttribute("error", "Could not start the Focus update.");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            redirect.addFlashAttribute("error", "Could not confirm that the Focus update started.");
        }
        return "redirect:/settings";
    }

    private static List<String> updateCommand(Path project) {
        if (project == null) return null;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            Path updater = project.resolve("bin/mac/update");
            return Files.isExecutable(updater) ? List.of(updater.toString(), "--from-source") : null;
        }
        if (os.contains("win")) {
            Path updater = project.resolve("bin/windows/update.ps1");
            if (isWindowsService()) {
                return List.of("schtasks.exe", "/run", "/tn", "FocusTracker-Update");
            }
            return Files.isRegularFile(updater)
                    ? List.of("powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                            "-ExecutionPolicy", "Bypass", "-File", updater.toString(), "update")
                    : null;
        }
        Path updater = project.resolve("focus.sh");
        return Files.isExecutable(updater)
                ? List.of("systemd-run", "--user", "--collect", "--wait", updater.toString(), "update")
                : null;
    }

    private static boolean isWindowsService() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                && FocusStorage.isWindowsService();
    }

    private static Path findProjectRoot() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (Path candidate = current; candidate != null; candidate = candidate.getParent()) {
            if (Files.isRegularFile(candidate.resolve("pom.xml"))
                    && Files.isDirectory(candidate.resolve("bin"))) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean focusUpdateAvailable() {
        Path project = findProjectRoot();
        if (project == null || !Files.isDirectory(project.resolve(".git"))) return false;
        try {
            Process fetch = new ProcessBuilder("git", "-C", project.toString(), "fetch", "--quiet", "--prune", "origin")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!fetch.waitFor(20, TimeUnit.SECONDS)) {
                fetch.destroy();
                return false;
            }
            if (fetch.exitValue() != 0) return false;

            Process compare = new ProcessBuilder(
                    "git", "-C", project.toString(), "rev-list", "--count", "HEAD..@{upstream}")
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            try (var output = compare.getInputStream()) {
                if (!compare.waitFor(10, TimeUnit.SECONDS)) {
                    compare.destroy();
                    return false;
                }
                if (compare.exitValue() != 0) return false;
                String count = new String(output.readAllBytes()).trim();
                return count.matches("\\d+") && Integer.parseInt(count) > 0;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException ex) {
            return false;
        }
    }
}
