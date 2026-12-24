package com.jlshell.ui.swing;

import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SwingInteractionPerformanceTest {
    @Test void loadingSegmentUsesElapsedTimeAndSlowsAtBothEnds() {
        assertEquals(0, SwingLoadingBar.offset(120, 0));
        assertTrue(SwingLoadingBar.offset(120, 375_000_000L) < 30);
        assertEquals(60, SwingLoadingBar.offset(120, 750_000_000L));
        assertEquals(120, SwingLoadingBar.offset(120, 1_500_000_000L));
        assertEquals(60, SwingLoadingBar.offset(120, 2_250_000_000L));
        assertEquals(0, SwingLoadingBar.offset(120, 3_000_000_000L));
    }

    @Test void loadingTimerFollowsVisibilityProgressModeAndThemeChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var parent = new JPanel();
            var bar = new SwingLoadingBar();
            var ui = (SwingLoadingBar.LoadingUI) bar.getUI();
            try {
                parent.add(bar);
                assertFalse(ui.isAnimating());
                parent.addNotify();
                assertTrue(ui.isAnimating());
                bar.setVisible(false);
                assertTrue(bar.isDisplayable());
                assertFalse(ui.isAnimating());
                bar.setVisible(true);
                assertTrue(ui.isAnimating());
                bar.setIndeterminate(false);
                bar.setValue(867);
                assertEquals(867, bar.getValue());
                assertFalse(ui.isAnimating());
                bar.setIndeterminate(true);
                assertTrue(ui.isAnimating());
                bar.updateUI();
                assertFalse(ui.isAnimating());
                assertTrue(((SwingLoadingBar.LoadingUI) bar.getUI()).isAnimating());
            } finally {
                parent.removeNotify();
            }
            assertFalse(((SwingLoadingBar.LoadingUI) bar.getUI()).isAnimating());
        });
    }

    @Test void loadingBarSkipsIdenticalFramesAndRepaintsOnResize() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var bar = new SwingLoadingBar();
            var ui = (SwingLoadingBar.LoadingUI) bar.getUI();
            assertFalse(ui.advance(0));
            bar.setSize(160, 8);
            assertTrue(ui.advance(0));
            assertFalse(ui.advance(16_000_000L));
            assertTrue(ui.advance(750_000_000L));
            assertTrue(ui.advance(1_500_000_000L));
            assertFalse(ui.advance(1_516_000_000L));
            bar.setSize(280, 8);
            assertTrue(ui.advance(1_516_000_000L));
        });
    }

    @Test void tabDragProbesOnlyNeighboursAndDoesNotFlashOrReplayTheWholeOrderOnCancel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var tabs = new JTabbedPane() {
                int probes;
                @Override public Rectangle getBoundsAt(int i) {
                    probes++;
                    return super.getBoundsAt(i);
                }
            };
            for (int i = 0; i < 16; i++) {
                tabs.addTab("SSH", new JPanel());
                tabs.setTabComponentAt(i, new JLabel("Session " + i));
            }
            root.setContentPane(tabs);
            root.setSize(2400, 400);
            root.doLayout();
            tabs.doLayout();
            var source = tabs.getComponentAt(0);
            var neighbour = tabs.getTabComponentAt(1);
            var origin = neighbour.getLocation();
            var moves = new java.util.ArrayList<Integer>();
            Rectangle first = tabs.getBoundsAt(0);
            int x = (int) first.getCenterX(), y = (int) first.getCenterY();
            int destination = (int) tabs.getBoundsAt(4).getCenterX() + 5;
            try (var drag = new TabDragController(tabs, c -> {}, (c, i) -> fail("unexpected commit"), (c, i) -> {
                moves.add(i);
                int from = tabs.indexOfComponent(c);
                var label = tabs.getTabComponentAt(from);
                tabs.removeTabAt(from);
                tabs.insertTab("SSH", null, c, null, i);
                tabs.setTabComponentAt(i, label);
                tabs.setSelectedComponent(c);
                tabs.doLayout();
            }, (c, p) -> false, p -> fail("split hit testing is unnecessary inside the source strip"))) {
                drag.mousePressed(new MouseEvent(tabs, MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON1_DOWN_MASK,
                        x, y, 1, false, MouseEvent.BUTTON1));
                drag.mouseDragged(dragEvent(tabs, x + 6, y));
                tabs.probes = 0;
                drag.mouseDragged(dragEvent(tabs, x + 7, y));
                assertTrue(tabs.probes <= 4, "bounds probes: " + tabs.probes);
                drag.mouseDragged(dragEvent(tabs, destination, y));
                assertSame(source, tabs.getComponentAt(4));
                assertEquals(origin, neighbour.getLocation(), "the first animation frame must start at the old position");
                drag.mouseReleased(new MouseEvent(tabs, MouseEvent.MOUSE_RELEASED, 0, 0,
                        -20, -20, 1, false, MouseEvent.BUTTON1));
                assertSame(source, tabs.getComponentAt(0));
                assertEquals(origin, neighbour.getLocation());
                assertEquals(java.util.List.of(4, 0), moves);
            }
        });
    }

    @Test void movingWithinSameSplitPreviewOnlyRepaintsDraggedTab() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JRootPane();
            var layer = new TrackingLayer();
            var tabs = new JTabbedPane();
            tabs.addTab("SSH", new JPanel());
            tabs.setTabComponentAt(0, new JLabel("SSH"));
            root.setLayeredPane(layer);
            root.setContentPane(tabs);
            root.setSize(900, 600);
            root.doLayout();
            tabs.doLayout();
            Rectangle bounds = tabs.getBoundsAt(0);
            try (var drag = new TabDragController(tabs, c -> {}, (c, i) -> {}, (c, i) -> {},
                    (c, p) -> false, p -> new Rectangle(0, 60, 450, 540))) {
                drag.mousePressed(new MouseEvent(tabs, MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON1_DOWN_MASK,
                        bounds.x + bounds.width / 2, bounds.y + bounds.height / 2, 1, false, MouseEvent.BUTTON1));
                drag.mouseDragged(dragEvent(tabs, 220));
                assertEquals(1, layer.getComponentCountInLayer(JLayeredPane.DRAG_LAYER));
                layer.damage = null;
                drag.mouseDragged(dragEvent(tabs, 228));
                assertNotNull(layer.damage);
                assertTrue(layer.damage.contains(220, 230) && layer.damage.contains(228, 230));
                assertTrue(layer.damage.width < 200 && layer.damage.height < 100, layer.damage.toString());
                layer.damage = null;
                drag.mouseDragged(dragEvent(tabs, 228));
                assertNull(layer.damage);
            }
            assertEquals(0, layer.getComponentCountInLayer(JLayeredPane.DRAG_LAYER));
        });
    }

    private static MouseEvent dragEvent(JTabbedPane tabs, int x) {
        return dragEvent(tabs, x, 230);
    }

    private static MouseEvent dragEvent(JTabbedPane tabs, int x, int y) {
        return new MouseEvent(tabs, MouseEvent.MOUSE_DRAGGED, 0, MouseEvent.BUTTON1_DOWN_MASK,
                x, y, 0, false, MouseEvent.NOBUTTON);
    }

    private static final class TrackingLayer extends JLayeredPane {
        private Rectangle damage;
        @Override public void repaint(long tm, int x, int y, int width, int height) {
            var area = new Rectangle(x, y, width, height);
            damage = damage == null ? area : damage.union(area);
        }
    }
}
