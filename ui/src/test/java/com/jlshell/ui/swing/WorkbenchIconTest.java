package com.jlshell.ui.swing;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorkbenchIconTest {
    @Test void cachedGlyphsMatchPrintedVectorsAtDeviceResolution() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var cache = new WorkbenchIcon.RasterCache();
            var iconColor = UIManager.put("JLShell.icon", new Color(64, 150, 192, 172));
            var green = UIManager.put("JLShell.green", Color.GREEN);
            var secondary = UIManager.put("JLShell.secondary", Color.GRAY);
            try {
                for (var kind : WorkbenchIcon.Kind.values()) {
                    var icon = new WorkbenchIcon(kind);
                    var component = new JComponent() {
                        @Override protected void paintComponent(Graphics g) { icon.paintIcon(this, g, 2, 2); }
                    };
                    component.setSize(20, 20);
                    for (int scale : new int[]{1, 2, 3}) {
                        var vector = new BufferedImage(20 * scale, 20 * scale, BufferedImage.TYPE_INT_ARGB_PRE);
                        var cached = new BufferedImage(20 * scale, 20 * scale, BufferedImage.TYPE_INT_ARGB_PRE);
                        var g = vector.createGraphics();
                        var dest = cached.createGraphics();
                        try {
                            g.scale(scale, scale);
                            dest.scale(scale, scale);
                            component.print(g);
                            var glyph = cache.image(icon, component, dest);
                            assertEquals(16 * scale, glyph.getWidth());
                            dest.drawImage(glyph, 2, 2, 16, 16, null);
                            assertArrayEquals(((DataBufferInt) vector.getRaster().getDataBuffer()).getData(),
                                    ((DataBufferInt) cached.getRaster().getDataBuffer()).getData(), kind + " @" + scale);
                        } finally { g.dispose(); dest.dispose(); }
                    }
                }
            } finally {
                UIManager.put("JLShell.icon", iconColor);
                UIManager.put("JLShell.green", green);
                UIManager.put("JLShell.secondary", secondary);
            }
        });
    }

    @Test void resolvesButtonAndThemeColoursBeforeLookupAndEvictsOldColours() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var cache = new WorkbenchIcon.RasterCache();
            var button = new JButton();
            var close = new WorkbenchIcon(WorkbenchIcon.Kind.CLOSE);
            var g = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).createGraphics();
            var iconColor = UIManager.put("JLShell.icon", Color.BLUE);
            var secondary = UIManager.put("JLShell.secondary", Color.GRAY);
            var focusColor = UIManager.put("Component.focusColor", Color.ORANGE);
            var disabled = UIManager.put("Label.disabledForeground", Color.DARK_GRAY);
            try {
                var normal = cache.image(close, button, g);
                assertNotNull(normal);
                assertSame(normal, cache.image(new WorkbenchIcon(close.kind()), new JButton(), g));
                button.getModel().setRollover(true);
                var hover = cache.image(close, button, g);
                assertNotSame(normal, hover);
                UIManager.put("JLShell.icon", Color.RED);
                assertNotSame(hover, cache.image(close, button, g));
                button.setSelected(true);
                button.putClientProperty("JLShell.selectedRail", true);
                var rail = cache.image(close, button, g);
                button.setSelected(false);
                UIManager.put("JLShell.icon", Color.WHITE);
                assertSame(rail, cache.image(close, button, g));
                var pin = new WorkbenchIcon(WorkbenchIcon.Kind.PIN);
                var unpinned = cache.image(pin, button, g);
                button.setSelected(true);
                assertNotSame(unpinned, cache.image(pin, button, g));
                button.setSelected(false);
                button.setEnabled(false);
                assertNotSame(unpinned, cache.image(pin, button, g));
                button.setEnabled(true);
                for (int i = 0; i < 150; i++) {
                    UIManager.put("JLShell.icon", new Color(i, 0, 0));
                    cache.image(pin, button, g);
                }
                UIManager.put("JLShell.icon", Color.WHITE);
                assertNotSame(unpinned, cache.image(pin, button, g));
            } finally {
                UIManager.put("JLShell.icon", iconColor);
                UIManager.put("JLShell.secondary", secondary);
                UIManager.put("Component.focusColor", focusColor);
                UIManager.put("Label.disabledForeground", disabled);
                g.dispose();
            }
        });
    }

    @Test void transformedPrintingAndFadePassesKeepVectorPainting() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var cache = new WorkbenchIcon.RasterCache();
            var icon = new WorkbenchIcon(WorkbenchIcon.Kind.SSH);
            var target = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
            var g = target.createGraphics();
            var iconColor = UIManager.put("JLShell.icon", Color.BLUE);
            try {
                var component = new JComponent() {
                    @Override protected void paintComponent(Graphics printer) {
                        assertNull(cache.image(icon, this, (java.awt.Graphics2D) printer));
                    }
                };
                component.setSize(32, 32);
                component.print(g);
                var first = cache.image(icon, component, g);
                g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                assertNotSame(first, cache.image(icon, component, g));
                for (double scale : new double[]{1.25, 1.5, 1.75, 4}) {
                    g.setTransform(java.awt.geom.AffineTransform.getScaleInstance(scale, scale));
                    assertNull(cache.image(icon, component, g));
                }
                g.setTransform(java.awt.geom.AffineTransform.getTranslateInstance(.5, 0));
                assertNull(cache.image(icon, component, g));
                g.setTransform(java.awt.geom.AffineTransform.getRotateInstance(Math.PI / 2));
                assertNull(cache.image(icon, component, g));
                g.setTransform(new java.awt.geom.AffineTransform());
                g.setComposite(AlphaComposite.SrcOver.derive(.5f));
                assertNull(cache.image(icon, component, g));
            } finally {
                UIManager.put("JLShell.icon", iconColor);
                g.dispose();
            }
        });
    }
}
