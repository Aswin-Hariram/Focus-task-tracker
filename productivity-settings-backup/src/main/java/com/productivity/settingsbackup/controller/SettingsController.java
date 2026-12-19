package com.productivity.settingsbackup.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class SettingsController {

    @GetMapping("/settings")
    public String settings(Model model) {
        model.addAttribute("pageTitle", "Settings");
        model.addAttribute("supportsFolderPicker", FocusStorageController.supportsFolderPicker());
        model.addAttribute("focusUpdateSupported", updateCommand() != null);
        model.addAttribute("focusUpdateAvailable", focusUpdateAvailable());
        return "settings";
    }

    @PostMapping("/settings/update")
    public String update(HttpServletRequest request, RedirectAttributes redirect) {
        FocusStorageController.requireLocal(request);
        List<String> command = updateCommand();
        if (command == null) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "Automatic updates are unavailable");
        }
        Path project = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        try {
            new ProcessBuilder(command)
                    .directory(project.toFile())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            redirect.addFlashAttribute("success", "Focus update started. The application will restart when it is ready.");
        } catch (IOException ex) {
            redirect.addFlashAttribute("error", "Could not start the Focus update.");
        }
        return "redirect:/settings";
    }

    private static List<String> updateCommand() {
        Path project = findProjectRoot();
        if (project == null) return null;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            Path updater = project.resolve("bin/mac/update");
            return Files.isExecutable(updater) ? List.of(updater.toString(), "--from-source") : null;
        }
        if (os.contains("win")) {
            Path updater = project.resolve("bin/windows/focus.bat");
            return Files.isRegularFile(updater) ? List.of("cmd.exe", "/d", "/c", updater.toString(), "update") : null;
        }
        Path updater = project.resolve("focus.sh");
        return Files.isExecutable(updater) ? List.of(updater.toString(), "update") : null;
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
        } catch (IOException | InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
