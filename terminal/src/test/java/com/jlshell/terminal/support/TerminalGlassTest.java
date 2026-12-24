package com.jlshell.terminal.support;

import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.model.JediTerminal;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.service.ColorSchemeRegistry;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.concurrent.TimeUnit;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

class TerminalGlassTest {
    @Test void defaultGlassChangesOpacityWithoutAddingABlueCast() {
        var dark = TerminalColorScheme.dark();
        var glass = dark.withOpacity(.73);
        var light = TerminalColorScheme.light().withOpacity(.73);
        assertEquals(dark.background(), dark.glassBackground());
        assertEquals(light.background(), light.glassBackground());
        assertEquals(new Color(0x1e1f22), glass.glassBackground());
        assertEquals(dark.background(), new Color(glass.glassTint().getRGB()));
        assertEquals(.73, glass.opacity());
        assertEquals(OS.MAC.isCurrentOs() ? 223 : 169, glass.glassTint().getAlpha());
        assertEquals(169, light.glassTint().getAlpha());
        assertEquals(13, dark.withOpacity(0).glassTint().getAlpha());
        assertSame(dark.background(), dark.glassTint());
        assertEquals(dark.background(), glass.background());
        assertArrayEquals(dark.ansiColors(), glass.ansiColors());
    }

    @Test void customDarkSchemesKeepTheirExistingGlassTint() {
        var registry = new ColorSchemeRegistry(null, null);
        var custom = registry.copyScheme(TerminalColorScheme.dark(), "custom").withOpacity(.73);
        assertEquals(new Color(0x0d131c), custom.glassBackground());
        assertEquals(169, custom.glassTint().getAlpha());
    }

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
                assertEquals(scheme.background().getRGB(), image.getRGB(100, 90));
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, true);
                for (int i = 0; i < 3; i++) panel.paintComponent(graphics);
                Color painted = new Color(image.getRGB(100, 90), true);
                assertEquals(scheme.glassTint().getAlpha(), painted.getAlpha());
                assertEquals(scheme.glassBackground().getRed(), painted.getRed(), 1);
                assertEquals(scheme.glassBackground().getGreen(), painted.getGreen(), 1);
                assertEquals(scheme.glassBackground().getBlue(), painted.getBlue(), 1);
                settings.updateColorScheme(scheme.withOpacity(.05));
                for (int i = 0; i < 3; i++) panel.paintComponent(graphics);
                assertEquals(13, image.getRGB(100, 90) >>> 24);
                var pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
                assertTrue(java.util.Arrays.stream(pixels).anyMatch(pixel -> pixel == 0xff169bc8), "ANSI");
                assertTrue(java.util.Arrays.stream(pixels).anyMatch(pixel -> pixel == scheme.foreground().getRGB()), "text");
                root.putClientProperty(RefreshableTerminalPanel.BACKDROP_ACTIVE, false);
                panel.paintComponent(graphics);
                assertEquals(scheme.background().getRGB(), image.getRGB(100, 90));
            } finally { graphics.dispose(); panel.dispose(); }
        }).get(15, TimeUnit.SECONDS);
    }
}
