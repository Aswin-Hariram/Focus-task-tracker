import java.awt.Desktop;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

public final class FocusTray {
    private boolean busy;
    private boolean updateAvailable;

    public static void main(String[] args) throws Exception {
        if (!SystemTray.isSupported()) {
            throw new IllegalStateException("Focus Tray requires a signed-in desktop session.");
        }
        Path state = Files.createDirectories(Path.of(System.getProperty("user.home"), ".focus"));
        try (var channel = FileChannel.open(state.resolve("tray.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) return;
            var iconPath = System.getProperty("focus.tray.icon");
            try (var logo = iconPath == null ? FocusTray.class.getResourceAsStream("/focus-tray.png")
                    : Files.newInputStream(Path.of(iconPath))) {
                if (logo == null) throw new IllegalStateException("The Focus tray logo is missing.");
                var image = ImageIO.read(logo);
                if (image == null) throw new IllegalStateException("Could not read the Focus tray logo.");
                EventQueue.invokeAndWait(() -> new FocusTray().install(args, image));
            }
            new java.util.concurrent.CountDownLatch(1).await();
        }
    }

    private void install(String[] args, java.awt.Image image) {
        var tray = SystemTray.getSystemTray();
        var menu = new PopupMenu();
        var icon = new TrayIcon(image, "Focus", menu);
        icon.setImageAutoSize(true);
        var open = new MenuItem("Open in browser");
        open.addActionListener(event -> {
            try {
                Desktop.getDesktop().browse(URI.create(args[0]));
            } catch (Exception ex) {
                showError("Open " + args[0] + " in your browser.");
            }
        });
        menu.add(open);
        menu.addSeparator();
        addServiceAction(menu, "Start", args, "service-start");
        addServiceAction(menu, "Stop", args, "stop");
        addServiceAction(menu, "Restart", args, "restart");
        menu.addSeparator();
        var checkUpdates = new MenuItem("Check for updates");
        menu.add(checkUpdates);
        menu.addSeparator();
        var quit = new MenuItem("Quit Focus Tray");
        quit.addActionListener(event -> System.exit(0));
        menu.add(quit);
        icon.addActionListener(event -> open.getActionListeners()[0].actionPerformed(event));
        try {
            tray.add(icon);
        } catch (java.awt.AWTException ex) {
            throw new IllegalStateException("Could not add Focus to the system tray.", ex);
        }
        var checks = Executors.newSingleThreadScheduledExecutor();
        checkUpdates.addActionListener(event -> checks.execute(() -> checkUpdates(icon, image, true)));
        checks.scheduleWithFixedDelay(() -> checkUpdates(icon, image, false), 0, 6, TimeUnit.HOURS);
    }

    private void checkUpdates(TrayIcon icon, java.awt.Image image, boolean manual) {
        try {
            boolean available = newerVersionAvailable();
            EventQueue.invokeLater(() -> {
                boolean newlyAvailable = available && !updateAvailable;
                updateAvailable = available;
                icon.setImage(available ? updateBadge(image) : image);
                icon.setToolTip(available ? "Focus · Update available" : "Focus");
                String message = available ? "An update is available. Open Focus to update from Settings."
                                           : "Focus is up to date.";
                if (manual) {
                    javax.swing.JOptionPane.showMessageDialog(null, message, "Focus",
                            javax.swing.JOptionPane.INFORMATION_MESSAGE);
                } else if (newlyAvailable) {
                    icon.displayMessage("Focus", message, TrayIcon.MessageType.INFO);
                }
            });
        } catch (Exception ex) {
            if (manual) EventQueue.invokeLater(() -> showError("Could not check for updates. " + ex.getMessage()));
        }
    }

    private static boolean newerVersionAvailable() throws Exception {
        String iconPath = System.getProperty("focus.tray.icon");
        if (iconPath != null) {
            Path checkout = Path.of(iconPath).toAbsolutePath().getParent();
            while (checkout != null && !Files.exists(checkout.resolve(".git"))) checkout = checkout.getParent();
            if (checkout == null) throw new IllegalStateException("The Focus Git checkout is unavailable.");
            git(checkout, "fetch", "--quiet", "origin");
            String revision = git(checkout, "rev-parse", "HEAD");
            String upstream = "@{upstream}";
            if (System.getProperty("os.name").startsWith("Windows")) {
                Path installedRevision = checkout.resolve("bin/windows/.focus-installed-revision");
                if (!Files.isRegularFile(installedRevision)) {
                    throw new IllegalStateException("The updater did not record the installed version. Update Focus again to enable version checks.");
                }
                var installed = Files.readAllLines(installedRevision);
                if (installed.isEmpty() || !installed.get(0).matches("[0-9a-f]{40}")) {
                    throw new IllegalStateException("The installed Focus revision is unavailable.");
                }
                revision = installed.get(0);
                if (installed.size() > 1 && !installed.get(1).isBlank()) {
                    upstream = "refs/remotes/origin/" + installed.get(1);
                } else {
                    // Older installers cloned the default branch independently of this checkout.
                    upstream = git(checkout, "symbolic-ref", "refs/remotes/origin/HEAD");
                }
            }
            String latest = git(checkout, "rev-parse", "--verify", upstream);
            return !revision.equals(latest)
                    && git(checkout, "merge-base", revision, latest).equals(revision);
        }

        try (var source = FocusTray.class.getResourceAsStream("/focus-revision.txt")) {
            String revision = source == null ? "" : new String(source.readAllBytes()).strip();
            if (!revision.matches("[0-9a-f]{40}")) {
                throw new IllegalStateException("This build has no Git revision to compare.");
            }
            var request = HttpRequest.newBuilder(URI.create(
                    "https://api.github.com/repos/Aswin-Hariram/Focus-task-tracker/compare/" + revision + "...main"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/vnd.github+json").build();
            var response = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                    .send(request, HttpResponse.BodyHandlers.ofString());
            var ahead = java.util.regex.Pattern.compile("\"ahead_by\"\\s*:\\s*(\\d+)").matcher(response.body());
            if (response.statusCode() != 200 || !ahead.find()) {
                throw new IllegalStateException("GitHub could not compare this build with the latest version.");
            }
            return Long.parseLong(ahead.group(1)) > 0;
        }
    }

    private static String git(Path checkout, String... args) throws Exception {
        var command = new ArrayList<>(java.util.List.of("git", "-C", checkout.toString()));
        command.addAll(Arrays.asList(args));
        var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        var process = builder.start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("The Git request timed out.");
        }
        try (var output = process.getInputStream()) {
            if (process.exitValue() != 0) throw new IllegalStateException("Git could not compare the installed and upstream versions.");
            return new String(output.readAllBytes()).strip();
        }
    }

    private static BufferedImage updateBadge(java.awt.Image logo) {
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.drawImage(logo, 0, 0, 32, 32, null);
        graphics.setColor(Color.WHITE);
        graphics.fillOval(19, 0, 13, 13);
        graphics.setColor(new Color(0xD97706));
        graphics.fillOval(21, 2, 9, 9);
        graphics.dispose();
        return image;
    }

    private void addServiceAction(PopupMenu menu, String label, String[] args, String action) {
        var item = new MenuItem(label);
        item.addActionListener(event -> {
            if (busy) return;
            busy = true;
            new Thread(() -> {
                String error = null;
                try {
                    var command = new ArrayList<>(Arrays.asList(args).subList(1, args.length));
                    command.add(action);
                    var process = new ProcessBuilder(command).redirectErrorStream(true).start();
                    String output;
                    try (var stream = process.getInputStream()) {
                        byte[] sample = stream.readNBytes(1024);
                        stream.transferTo(java.io.OutputStream.nullOutputStream());
                        output = new String(sample).strip();
                    }
                    if (process.waitFor() != 0) error = output;
                } catch (Exception ex) {
                    error = ex.getMessage() == null ? "Could not run the service command." : ex.getMessage();
                }
                String message = error;
                EventQueue.invokeLater(() -> {
                    busy = false;
                    if (message != null) showError(label + " failed. " + message);
                });
            }, "focus-tray-service").start();
        });
        menu.add(item);
    }

    private static void showError(String message) {
        javax.swing.JOptionPane.showMessageDialog(null, message, "Focus", javax.swing.JOptionPane.ERROR_MESSAGE);
    }
}
