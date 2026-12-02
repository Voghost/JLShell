package com.jlshell.terminal.support;

import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jlshell.core.model.FontProfile;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.terminal.model.TerminalRuntimeSettings;
import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.awt.event.InputEvent;
import java.awt.event.MouseWheelEvent;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalVisualRefreshTest {

    @Test
    void controlWheelZoomsOnlyThisTerminalAndMenuRestoresTheLatestSetting() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var initial = new FontProfile("Monospaced", 13, false, 1);
            var defaultSize = new AtomicInteger(13);
            var settings = new JlshellSettingsProvider(initial, TerminalColorScheme.dark(),
                    TerminalRuntimeSettings.defaults(), null, defaultSize::get);
            var otherTerminal = new JlshellSettingsProvider(initial, TerminalColorScheme.dark());
            var style = new StyleState();
            var panel = new CountingPanel(settings, new TerminalTextBuffer(80, 24, style), style);
            panel.init(new javax.swing.JScrollBar());
            try {
                panel.refreshVisuals();
                int baseline = panel.resizes;
                var normalDispatches = new AtomicInteger();
                panel.addMouseWheelListener(event -> normalDispatches.incrementAndGet());

                panel.dispatchEvent(wheel(panel, 0, -1));
                assertEquals(1, normalDispatches.get());
                assertEquals(13, settings.getTerminalFontSize());
                int ctrl = InputEvent.CTRL_DOWN_MASK;
                assertTrue(dispatchWheel(panel, ctrl, -1));
                assertEquals(14, settings.getTerminalFontSize());
                assertEquals(14, settings.getTerminalFontFor('中', Font.PLAIN).getSize());
                assertEquals(baseline + 1, panel.resizes);
                assertTrue(dispatchWheel(panel, ctrl, 1));
                assertEquals(13, settings.getTerminalFontSize());
                assertTrue(dispatchWheel(panel, ctrl, -.4));
                assertEquals(13, settings.getTerminalFontSize());
                assertTrue(dispatchWheel(panel, ctrl, -.7));
                assertEquals(14, settings.getTerminalFontSize());
                assertEquals(1, normalDispatches.get());
                assertEquals(13, otherTerminal.getTerminalFontSize());

                settings.updateFontProfile(new FontProfile("Monospaced", 19, false, 1.2));
                assertEquals(14, settings.getTerminalFontSize());
                assertEquals(1.2f, settings.getLineSpacing());
                defaultSize.set(17);
                panel.setPopupPresenter((invoker, x, y, actions) -> {
                    var reset = actions.stream().filter(action -> "terminal.action.resetFontSize".equals(action.label()))
                            .findFirst().orElseThrow();
                    assertTrue(reset.enabled());
                    reset.action().run();
                });
                panel.createPopupMenu(panel).show(panel, 0, 0);
                assertEquals(17, settings.getTerminalFontSize());
                assertEquals(1.2f, settings.getLineSpacing());

                dispatchWheel(panel, ctrl, -40);
                assertEquals(32, settings.getTerminalFontSize());
                dispatchWheel(panel, ctrl, 40);
                assertEquals(8, settings.getTerminalFontSize());
            } finally {
                panel.dispose();
            }
        }).get(10, TimeUnit.SECONDS);
    }

    private static boolean dispatchWheel(CountingPanel panel, int modifiers, double rotation) {
        var event = wheel(panel, modifiers, rotation);
        panel.dispatchEvent(event);
        return event.isConsumed();
    }

    private static MouseWheelEvent wheel(CountingPanel panel, int modifiers, double rotation) {
        return new MouseWheelEvent(panel, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(), modifiers,
                10, 10, 10, 10, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, (int) rotation, rotation);
    }

    @Test
    void existingTextAndHistoryFollowThemeWhileRemoteRgbRemainsLiteral() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var settings = new JlshellSettingsProvider(new FontProfile("Monospaced", 13, false, 1), TerminalColorScheme.light());
            var style = new StyleState(); style.setDefaultStyle(settings.defaultTextStyle());
            var buffer = new TerminalTextBuffer(40, 4, style);
            var panel = new RefreshableTerminalPanel(settings, buffer, style, settings, key -> key);
            panel.init(new javax.swing.JScrollBar()); panel.setSize(panel.getPreferredSize());
            var terminal = new com.jediterm.terminal.model.JediTerminal(panel, buffer, style);
            panel.setCoordAccessor(terminal);
            try {
                terminal.reset(true);
                terminal.writeCharacters("banner");
                var existing = buffer.getStyledCharAt(0, 0).getSecond();
                org.junit.jupiter.api.Assertions.assertNotEquals(existing.getForeground(), existing.getBackground());
                var explicit = com.jediterm.terminal.TerminalColor.rgb(248, 250, 252);
                terminal.characterAttributes(new com.jediterm.terminal.TextStyle(null, explicit));
                terminal.carriageReturn(); terminal.newLine(); terminal.writeCharacters("remote RGB");
                var remoteStyle = buffer.getStyledCharAt(0, 1).getSecond();
                terminal.characterAttributes(settings.defaultTextStyle());
                for (int i = 0; i < 8; i++) { terminal.carriageReturn(); terminal.newLine(); terminal.writeCharacters("output"); }
                for (var scheme : new TerminalColorScheme[]{TerminalColorScheme.dark(), TerminalColorScheme.light(), TerminalColorScheme.dark()}) {
                    settings.updateColorScheme(scheme); panel.refreshVisuals();
                    var expected = new com.jediterm.core.Color(scheme.background().getRed(), scheme.background().getGreen(), scheme.background().getBlue());
                    assertEquals(expected, existing.getBackground().toColor());
                    assertEquals(expected, buffer.getStyledCharAt(0, -buffer.getHistoryLinesCount()).getSecond().getBackground().toColor());
                    assertEquals(explicit, remoteStyle.getBackground());
                    assertEquals(new com.jediterm.core.Color(248, 250, 252), remoteStyle.getBackground().toColor());
                    var image = new java.awt.image.BufferedImage(panel.getWidth(), panel.getHeight(), java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    try { panel.paintComponent(graphics); } finally { graphics.dispose(); }
                    assertEquals(scheme.background().getRGB(), image.getRGB(0, 0));
                }
            } finally { panel.dispose(); }
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void colorRefreshDoesNotResizeButFontAndLineSpacingDo() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            var settings = new JlshellSettingsProvider(new FontProfile("Monospaced", 13, false, 1),
                    TerminalColorScheme.dark());
            StyleState style = new StyleState();
            CountingPanel panel = new CountingPanel(settings, new TerminalTextBuffer(80, 24, style), style);
            panel.init(new javax.swing.JScrollBar());
            try {
                panel.refreshVisuals();
                int baseline = panel.resizes;
                settings.updateColorScheme(TerminalColorScheme.dark());
                panel.refreshVisuals();
                assertEquals(baseline, panel.resizes);
                settings.updateFontProfile(new FontProfile("Monospaced", 15, false, 1));
                panel.refreshVisuals();
                assertEquals(baseline + 1, panel.resizes);
                settings.updateFontProfile(new FontProfile("Monospaced", 15, false, 1.2));
                panel.refreshVisuals();
                assertEquals(baseline + 2, panel.resizes);
            } finally {
                panel.dispose();
            }
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void combinesQueuedRefreshesAndCompletesAllCallers() throws Exception {
        var widget = SwingExecutors.supplyOnEdtAsync(() -> JlshellJediTermWidget.create(80, 24,
                new JlshellSettingsProvider(new FontProfile("Monospaced", 13, false, 1), TerminalColorScheme.dark()),
                key -> key)).get(10, TimeUnit.SECONDS);
        try {
            // 在同一 EDT 回调中请求两次：刷新将在下一个调度周期执行。
            CompletableFuture<Void> completion = SwingExecutors.supplyOnEdtAsync(() -> {
                var first = widget.requestVisualRefresh();
                var second = widget.requestVisualRefresh();
                assertSame(first, second);
                return first;
            }).get(10, TimeUnit.SECONDS);
            completion.get(10, TimeUnit.SECONDS);
            widget.requestVisualRefresh().get(10, TimeUnit.SECONDS);
        } finally {
            SwingExecutors.runOnEdtAsync(widget::close).get(10, TimeUnit.SECONDS);
        }
    }

    private static final class CountingPanel extends RefreshableTerminalPanel {
        private int resizes;

        private CountingPanel(JlshellSettingsProvider settings, TerminalTextBuffer buffer, StyleState style) {
            super(settings, buffer, style, settings, key -> key);
        }

        @Override
        protected void reinitFontAndResize() {
            resizes++;
            super.reinitFontAndResize();
        }
    }
}
