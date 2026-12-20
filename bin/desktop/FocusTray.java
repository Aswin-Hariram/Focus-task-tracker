import java.awt.Desktop;
import java.awt.EventQueue;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import javax.imageio.ImageIO;

public final class FocusTray {
    private boolean busy;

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
        var quit = new MenuItem("Quit Focus Tray");
        quit.addActionListener(event -> System.exit(0));
        menu.add(quit);
        icon.addActionListener(event -> open.getActionListeners()[0].actionPerformed(event));
        try {
            tray.add(icon);
        } catch (java.awt.AWTException ex) {
            throw new IllegalStateException("Could not add Focus to the system tray.", ex);
        }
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
