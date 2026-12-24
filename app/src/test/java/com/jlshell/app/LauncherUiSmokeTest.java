package com.jlshell.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** 独立进程冷启动：检查真实屏幕首帧，而不是手动 window.paint 的离屏图。 */
@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class LauncherUiSmokeTest {
    @TempDir Path temporary;

    @Test void paintsSplashBeforeJavaFxAndHandsOffToWorkbench() throws Exception {
        Path log = temporary.resolve("launch.log");
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--add-exports=java.desktop/sun.swing=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.swing=ALL-UNNAMED",
                "--add-opens=java.desktop/javax.swing=ALL-UNNAMED",
                "-Duser.home=" + temporary.resolve("home"), "-Djlshell.ui.preview=true",
                "-Dapple.awt.application.name=JLShell", "-Djlshell.ui.renderer=swing",
                "-cp", System.getProperty("java.class.path"), Probe.class.getName())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(40, TimeUnit.SECONDS), () -> read(log));
            assertEquals(0, child.exitValue(), () -> read(log));
            assertTrue(read(log).contains("NATIVE_STARTUP_READY"), () -> read(log));
        } finally { if (child.isAlive()) child.destroyForcibly(); }
    }

    private static String read(Path path) {
        try { return Files.readString(path); } catch (Exception error) { return error.toString(); }
    }

    public static class Probe {
        private static <T> T edt(Callable<T> action) throws Exception {
            FutureTask<T> task = new FutureTask<>(action); SwingUtilities.invokeLater(task);
            return task.get(10, TimeUnit.SECONDS);
        }
        public static void main(String[] args) {
            try {
                Launcher.showStartupBeforeToolkit();
                Rectangle bounds = edt(() -> {
                    Window splash = java.util.Arrays.stream(Window.getWindows())
                            .filter(w -> "startup.splash".equals(w.getName()) && w.isShowing()).findFirst().orElseThrow();
                    return new Rectangle(splash.getLocationOnScreen(), splash.getSize());
                });
                Robot robot = new Robot(); robot.delay(180);
                BufferedImage screen = robot.createScreenCapture(bounds);
                int dark = 0, title = 0;
                for (int y = 15; y < screen.getHeight() - 15; y++) for (int x = 15; x < screen.getWidth() - 15; x++) {
                    Color pixel = new Color(screen.getRGB(x, y));
                    // Allow for display color profiles around the #25282c to #191a1d gradient.
                    int red = pixel.getRed(), green = pixel.getGreen(), blue = pixel.getBlue();
                    if (red >= 18 && red <= 45 && Math.abs(green - red - 2) <= 5
                            && Math.abs(blue - red - 5) <= 6) dark++;
                    if (x >= 132 && x < 330 && y >= 48 && y < 100
                            && red > 200 && green > 200 && blue > 200) title++;
                }
                assertTrue(dark > (screen.getWidth() - 30) * (screen.getHeight() - 30) * .8,
                        "Native splash must show the charcoal background");
                assertTrue(title > 250, "The first frame must include the JLShell title");
                Path output = Path.of("..", "ui", "target", "review", "startup-native-first-frame.png");
                Files.createDirectories(output.getParent()); ImageIO.write(screen, "png", output.toFile());
                Thread observer = new Thread(() -> {
                    try {
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                        while (System.nanoTime() < deadline) {
                            boolean ready = edt(() -> {
                                boolean main = java.util.Arrays.stream(Window.getWindows()).anyMatch(w -> w instanceof JFrame && w.isShowing() && ((JFrame) w).getTitle().contains("JLShell"));
                                boolean splash = java.util.Arrays.stream(Window.getWindows()).anyMatch(w -> "startup.splash".equals(w.getName()) && w.isDisplayable());
                                return main && !splash;
                            });
                            if (ready) { System.out.println("NATIVE_STARTUP_READY"); System.exit(0); }
                            Thread.sleep(50);
                        }
                        throw new AssertionError("Workbench did not replace splash");
                    } catch (Throwable failure) { failure.printStackTrace(); System.exit(2); }
                }, "startup-observer");
                observer.setDaemon(true); observer.start();
                JlShellDesktopApplication.launch();
            } catch (Throwable failure) { failure.printStackTrace(); System.exit(2); }
        }
    }
}
