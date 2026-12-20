package com.jlshell.ui.swing;

import com.jlshell.terminal.support.RefreshableTerminalPanel;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.swing.*;
import java.awt.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;

/** Child repaint must not bypass the rounded clip, as terminal/tree updates used to do. */
@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class IslandPanelRepaintTest {
    // A BufferedImage never hits the Metal readback path. Exercise the same two
    // painting origins as a live terminal, including an inherited non-rectangular clip.
    @Test void nestedGlassRepaintsLeaveTheEventQueueResponsive() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            JFrame window = new JFrame();
            try {
                new TerminalBackdrop(window).prepare(true);
                var workspace = new IslandPanel(new BorderLayout(), "canvas");
                var tab = new IslandPanel(new BorderLayout(), "canvas");
                var terminal = new JPanel();
                terminal.setOpaque(false);
                tab.add(terminal);
                workspace.add(tab);
                window.setContentPane(workspace);
                window.setSize(1162, 520);
                window.setLocationRelativeTo(null);
                WorkbenchGlass.setTransparency(window.getRootPane(), 44);
                window.getRootPane().putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                window.setVisible(true);
                assertEquals(44, WorkbenchGlass.transparency(tab));
                Runnable blink = () -> terminal.paintImmediately(0, 0, terminal.getWidth(), terminal.getHeight());
                blink.run();
                // Generous hang guard, not a frame rate requirement. The Metal
                // regression blocked for about a second on every idle repaint.
                assertTimeout(Duration.ofSeconds(5), () -> {
                    for (int i = 0; i < 16; i++) blink.run();
                    Toolkit.getDefaultToolkit().sync();
                });
            } finally { window.dispose(); }
        });
    }

    @Test void childImmediateRepaintKeepsAllFourCornersClipped() throws Exception {
        AtomicReference<JFrame> frame = new AtomicReference<>();
        AtomicReference<JPanel> child = new AtomicReference<>();
        AtomicReference<Rectangle> bounds = new AtomicReference<>();
        Color outside = new Color(45, 96, 135), inside = new Color(105, 43, 61);
        SwingUtilities.invokeAndWait(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", "SansSerif", 13);
            JFrame window = new JFrame();
            window.setUndecorated(true);
            window.setAlwaysOnTop(true);
            JPanel root = new JPanel(new BorderLayout());
            root.setBackground(outside);
            root.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
            IslandPanel rounded = new IslandPanel(new BorderLayout(), "canvas");
            JPanel content = new JPanel();
            content.setBackground(inside);
            rounded.add(content);
            root.add(rounded);
            window.setContentPane(root);
            window.setSize(240, 180);
            window.setLocationRelativeTo(null);
            window.setVisible(true);
            frame.set(window);
            child.set(content);
            bounds.set(new Rectangle(content.getLocationOnScreen(), content.getSize()));
        });
        try {
            Robot robot = new Robot();
            robot.waitForIdle();
            robot.delay(100);
            for (int repaint = 0; repaint < 2; repaint++) {
                int transparency = repaint == 0 ? 0 : 24;
                SwingUtilities.invokeAndWait(() -> {
                    var root = frame.get().getRootPane();
                    WorkbenchGlass.setTransparency(root, transparency);
                    root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                    child.get().paintImmediately(0, 0, child.get().getWidth(), child.get().getHeight());
                });
                robot.waitForIdle();
                robot.delay(80);
                Rectangle area = bounds.get();
                for (Point corner : new Point[]{new Point(0, 0), new Point(area.width - 1, 0),
                        new Point(0, area.height - 1), new Point(area.width - 1, area.height - 1)})
                    assertEquals(outside, robot.getPixelColor(area.x + corner.x, area.y + corner.y), "Child repaint must respect all island corners");
                assertEquals(inside, robot.getPixelColor(area.x + area.width / 2, area.y + area.height / 2));
            }
        } finally { SwingUtilities.invokeAndWait(() -> frame.get().dispose()); }
    }
}
