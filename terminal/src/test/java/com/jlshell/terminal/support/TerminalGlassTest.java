package com.jlshell.terminal.support;

import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.JediTerminal;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import java.awt.image.BufferedImage;
import java.util.concurrent.TimeUnit;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalGlassTest {
    @Test void onlyDefaultCellsRevealANativeBackdropAndRepaintsNeverAccumulateTint() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var scheme = TerminalColorScheme.dark().withOpacity(.72);
            var settings = new JlshellSettingsProvider(new FontProfile("Monospaced", 14, false, 1.2), scheme);
            var style = new StyleState();
            style.setDefaultStyle(settings.defaultTextStyle());
            var buffer = new TerminalTextBuffer(60, 10, style);
            var panel = new RefreshableTerminalPanel(settings, buffer, style, settings, key -> key, new TerminalWheelInput(true));
            var root = new JRootPane();
            root.setContentPane(panel);
            panel.init(new JScrollBar());
            panel.setSize(panel.getPreferredSize());
            var terminal = new JediTerminal(panel, buffer, style);
            panel.setCoordAccessor(terminal);
            var image = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_ARGB_PRE);
            var graphics = image.createGraphics();
            try {
                terminal.writeCharacters("SSH - terminal");
                terminal.characterAttributes(new TextStyle(null, TerminalColor.rgb(22, 155, 200)));
                terminal.writeCharacters("   ");
                panel.paintComponent(graphics);
                assertEquals(255, image.getRGB(100, 90) >>> 24);
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                for (int i = 0; i < 3; i++) panel.paintComponent(graphics);
                assertEquals(184, image.getRGB(100, 90) >>> 24);
                var pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
                assertTrue(java.util.Arrays.stream(pixels).anyMatch(pixel -> pixel == 0xff169bc8), "ANSI");
                assertTrue(java.util.Arrays.stream(pixels).anyMatch(pixel -> pixel == 0xffffffff), "text");
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                panel.paintComponent(graphics);
                assertEquals(255, image.getRGB(100, 90) >>> 24);
            } finally { graphics.dispose(); panel.dispose(); }
        }).get(15, TimeUnit.SECONDS);
    }
}
