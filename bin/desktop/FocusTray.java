import java.awt.Desktop;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.RenderingHints;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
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
import javax.swing.*;
import javax.swing.border.EmptyBorder;

public final class FocusTray {
    private boolean busy;
    private boolean updateAvailable;
    private JDialog updateDialog;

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
        if (System.getProperty("os.name").startsWith("Mac")) {
            var uninstall = new MenuItem("Uninstall Focus…");
            uninstall.addActionListener(event -> confirmUninstall(args));
            menu.add(uninstall);
        }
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
        checkUpdates.addActionListener(event -> checks.execute(() -> checkUpdates(icon, image, args, true)));
        checks.scheduleWithFixedDelay(() -> checkUpdates(icon, image, args, false), 0, 6, TimeUnit.HOURS);
    }

    private void checkUpdates(TrayIcon icon, java.awt.Image image, String[] args, boolean manual) {
        try {
            boolean available = newerVersionAvailable();
            boolean dark = available && desktopUsesDarkMode();
            EventQueue.invokeLater(() -> {
                boolean newlyAvailable = available && !updateAvailable;
                updateAvailable = available;
                icon.setImage(available ? updateBadge(image) : image);
                icon.setToolTip(available ? "Focus · Update available" : "Focus");
                if (available && (manual || newlyAvailable)) {
                    showUpdateDialog(image, args, dark);
                } else if (!available) {
                    if (updateDialog != null) updateDialog.dispose();
                    if (manual) JOptionPane.showMessageDialog(null, "Focus is up to date.", "Focus",
                            JOptionPane.INFORMATION_MESSAGE);
                }
            });
        } catch (Exception ex) {
            if (manual) EventQueue.invokeLater(() -> showError("Could not check for updates. " + ex.getMessage()));
        }
    }

    private void showUpdateDialog(java.awt.Image image, String[] args, boolean dark) {
        if (updateDialog != null && updateDialog.isShowing()) {
            updateDialog.toFront();
            return;
        }
        var dialog = new JDialog((java.awt.Frame) null, "Focus update");
        updateDialog = dialog;
        dialog.setIconImage(image);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        Color surface = new Color(dark ? 0x19273C : 0xF8FAFF);
        Color text = new Color(dark ? 0xE8EFFA : 0x14264A);
        Color secondary = new Color(dark ? 0xBDCCE0 : 0x52647E);
        var panel = new JPanel(new BorderLayout(0, 20));
        panel.setBorder(new EmptyBorder(24, 26, 20, 26));
        panel.setBackground(surface);
        var title = new JLabel("Update available",
                new ImageIcon(image.getScaledInstance(36, 36, java.awt.Image.SCALE_SMOOTH)), JLabel.LEADING);
        title.setIconTextGap(12);
        title.setForeground(text);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        panel.add(title, BorderLayout.NORTH);

        boolean packaged = System.getProperty("focus.tray.icon") == null;
        var description = new JLabel(packaged
                ? "<html>A newer version of Focus is available.<br>Open the installation instructions to get the update.</html>"
                : "<html>A newer version of Focus is available.<br>Focus will restart during installation.</html>");
        description.setForeground(secondary);
        panel.add(description, BorderLayout.CENTER);

        var actions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        actions.setOpaque(false);
        var later = updateDialogButton("Later", text, surface, new Color(dark ? 0x415573 : 0xCBD9ED));
        later.addActionListener(event -> dialog.dispose());
        Color primary = new Color(0x2563EB);
        var update = updateDialogButton(packaged ? "Open update instructions" : "Update Focus",
                Color.WHITE, primary, primary);
        update.addActionListener(event -> {
            if (packaged) {
                try {
                    Desktop.getDesktop().browse(URI.create(args[0]).resolve("/instructions"));
                    dialog.dispose();
                } catch (Exception ex) {
                    showError("Could not open the Focus update instructions.");
                }
            } else if (runAction("Update", args, "update")) {
                dialog.dispose();
            }
        });
        actions.add(later);
        actions.add(update);
        panel.add(actions, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.getRootPane().setDefaultButton(update);
        dialog.getRootPane().registerKeyboardAction(event -> dialog.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setVisible(true);
        dialog.toFront();
    }

    private static JButton updateDialogButton(String label, Color foreground, Color background, Color border) {
        var button = new JButton(label);
        button.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        button.setForeground(foreground);
        button.setBackground(background);
        button.setOpaque(true);
        button.setFont(button.getFont().deriveFont(Font.BOLD));
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(border), new EmptyBorder(8, 15, 8, 15)));
        return button;
    }

    private static boolean desktopUsesDarkMode() {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        var command = windows
                ? java.util.List.of("reg.exe", "query",
                        "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme")
                : java.util.List.of("/usr/bin/defaults", "read", "-g", "AppleInterfaceStyle");
        try {
            var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            try (var output = process.getInputStream()) {
                String value = new String(output.readAllBytes()).strip();
                return process.exitValue() == 0 && (windows ? value.endsWith("0x0") : value.equals("Dark"));
            }
        } catch (java.io.IOException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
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

    private void confirmUninstall(String[] args) {
        if (busy) return;
        Object[] options = {"Uninstall", "Cancel"};
        int choice = JOptionPane.showOptionDialog(null,
                "Uninstall Focus and remove its background services? Your tasks and database will be kept.",
                "Uninstall Focus", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[1]);
        if (choice == 0) runAction("Uninstall Focus", args, "uninstall");
    }

    private void addServiceAction(PopupMenu menu, String label, String[] args, String action) {
        var item = new MenuItem(label);
        item.addActionListener(event -> runAction(label, args, action));
        menu.add(item);
    }

    private boolean runAction(String label, String[] args, String action) {
        if (busy) return false;
        busy = true;
        new Thread(() -> {
            String error = null;
            try {
                var command = new ArrayList<>(Arrays.asList(args).subList(1, args.length));
                if ("update".equals(action) && System.getProperty("os.name").startsWith("Windows")) {
                    int controller = command.size() - 1;
                    command.set(controller, Path.of(command.get(controller)).resolveSibling("update.ps1").toString());
                }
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
        return true;
    }

    private static void showError(String message) {
        javax.swing.JOptionPane.showMessageDialog(null, message, "Focus", javax.swing.JOptionPane.ERROR_MESSAGE);
    }
}
