package com.jlshell.ui.swing.idea;

import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.support.SwingExecutors;
import com.jlshell.ui.swing.SwingTheme;
import com.jlshell.ui.theme.AppTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.awt.geom.AffineTransform;
import java.util.List;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class IdeaPopupRenderingTest {
    @Test void popupOutlineClipsCornersButKeepsStraightEdgesAtFractionalScale() {
        for (double scale : new double[]{1, 1.25, 1.5, 2}) {
            Shape shape = AffineTransform.getScaleInstance(scale, scale)
                    .createTransformedShape(IdeaPopupSurface.outline(0, 220, 64));
            assertRounded(shape, 220 * scale, 64 * scale);
        }
    }

    private static void assertRounded(Shape shape, double width, double height) {
        assertNotNull(shape);
        assertEquals(width, shape.getBounds2D().getWidth(), 0.01);
        assertEquals(height, shape.getBounds2D().getHeight(), 0.01);
        for (double x : new double[]{0.5, width - 0.5}) {
            for (double y : new double[]{0.5, height - 0.5}) {
                assertFalse(shape.contains(x, y));
                assertTrue(shape.contains(width / 2, y));
            }
            assertTrue(shape.contains(x, height / 2));
        }
    }

    @EnabledOnOs(OS.WINDOWS)
    @EnabledIfSystemProperty(named="jlshell.ui.smoke", matches="true")
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void windowsPopupExposesOwnerAtAllFourCornersAfterResize(boolean rejectAwtShape) throws Exception {
        var owner = SwingExecutors.supplyOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            JFrame frame = new JFrame();
            frame.setUndecorated(true);
            frame.getContentPane().setBackground(Color.GREEN);
            frame.setSize(400, 300);
            frame.setLocationRelativeTo(null);
            frame.setAlwaysOnTop(true);
            frame.setVisible(true);
            return frame;
        }).get(10, TimeUnit.SECONDS);
        try {
            var popup = SwingExecutors.supplyOnEdtAsync(() -> {
                JWindow window = new JWindow(owner) {
                    @Override public void setShape(Shape shape) {
                        if (rejectAwtShape && shape != null) throw new UnsupportedOperationException("Restricted desktop");
                        super.setShape(shape);
                    }
                };
                window.setType(Window.Type.POPUP);
                boolean alpha = IdeaPopupWindow.configure(window, false);
                JPanel content = new JPanel();
                content.setBackground(Color.BLACK);
                content.setPreferredSize(new Dimension(190, 80));
                window.setContentPane(new IdeaPopupSurface(content, alpha));
                window.pack();
                IdeaPopupWindow.decorate(window, false);
                window.setLocationRelativeTo(owner);
                window.setVisible(true);
                return window;
            }).get(10, TimeUnit.SECONDS);
            org.junit.jupiter.api.Assumptions.assumeTrue(SystemInfo.isWindows_10_orLater);
            Robot robot = new Robot();
            for (int delta : new int[]{0, 40}) {
                SwingUtilities.invokeAndWait(() -> popup.setSize(popup.getWidth() + delta, popup.getHeight() + delta));
                robot.waitForIdle();
                robot.delay(160);
                Rectangle area = SwingExecutors.supplyOnEdtAsync(() -> {
                    assertTrue(popup.isOpaque());
                    assertEquals(Boolean.TRUE, popup.getRootPane().getClientProperty(IdeaPopupWindow.SHAPED));
                    if (rejectAwtShape) assertNull(popup.getShape());
                    if (popup.getShape() != null) assertRounded(popup.getShape(), popup.getWidth(), popup.getHeight());
                    return popup.getBounds();
                }).get(5, TimeUnit.SECONDS);
                // Allow for native drop shadows. Only the owner has a bright green background.
                for (int x : new int[]{area.x, area.x + area.width - 1}) {
                    for (int y : new int[]{area.y, area.y + area.height - 1}) {
                        assertTrue(robot.getPixelColor(x, y).getGreen() > 140, "Popup covered owner corner");
                    }
                }
                assertTrue(robot.getPixelColor((int) area.getCenterX(), (int) area.getCenterY()).getGreen() < 80);
            }
        } finally {
            SwingUtilities.invokeAndWait(owner::dispose);
        }
    }

    @EnabledIfSystemProperty(named="jlshell.ui.smoke", matches="true")
    @Test void listRowsRepaintOnASolidBackingAndOnlyOwnerScrollDismissesThePopup() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK, "#3574f0", null, 13);
            JFrame owner = new JFrame();
            JPanel anchor = new JPanel();
            int[] scrolled = {0};
            anchor.addMouseWheelListener(e -> scrolled[0] += e.getWheelRotation());
            var rows = java.util.stream.IntStream.range(0, 24)
                    .mapToObj(i -> IdeaListPopup.Row.action("Item " + i, null, "", null, () -> {})).toList();
            try {
                owner.add(anchor);
                owner.setSize(500, 500);
                owner.setVisible(true);
                for (var popup : List.of(new IdeaListPopup(rows, 210, false, "", IdeaListPopup.Style.CONTEXT),
                        new IdeaListPopup(rows, "Search", "Empty", null))) {
                    try {
                        popup.show(anchor, 15, 10);
                        JList<?> list = (JList<?>) descendant(popup, JList.class);
                        assertEquals(JViewport.SIMPLE_SCROLL_MODE, ((JViewport) list.getParent()).getScrollMode());
                        var body = (JComponent) popup.getParent();
                        assertTrue(body.isOpaque(), "Local repaints must stop before AWT clears a translucent window");
                        var frame = new BufferedImage(body.getWidth(), body.getHeight(), BufferedImage.TYPE_INT_ARGB);
                        Graphics2D g = frame.createGraphics();
                        try {
                            for (int row : new int[]{1, 7, 2, 14, 9}) {
                                list.setSelectedIndex(row);
                                list.ensureIndexIsVisible(row);
                                Rectangle clip = SwingUtilities.convertRectangle(list, list.getCellBounds(row, row), body);
                                g.setClip(clip);
                                body.paint(g);
                                assertEquals(255, frame.getRGB(body.getWidth() / 2, (int) clip.getCenterY()) >>> 24);
                            }
                        } finally {
                            g.dispose();
                        }
                        wheel(list, 1);
                        assertTrue(popup.isShowing());
                        wheel(anchor, 0);
                        assertTrue(popup.isShowing());
                        wheel(anchor, 3);
                        assertFalse(popup.isShowing());
                    } finally {
                        popup.setVisible(false);
                    }
                }
                assertEquals(6, scrolled[0], "Closing the popup must not consume the terminal wheel event");
            } finally {
                owner.dispose();
            }
        }).get(15, TimeUnit.SECONDS);
    }

    private static void wheel(Component target, int rotation) {
        target.dispatchEvent(new MouseWheelEvent(target, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 5, 5, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, rotation));
    }

    @EnabledIfSystemProperty(named="jlshell.ui.smoke", matches="true")
    @Test void popupPreservesUiFontAndUsesOpaqueWindowsTextSurface() throws Exception {
        SwingExecutors.runOnEdtAsync(() -> {
            SwingTheme.install(AppTheme.DARK,"#3574f0",null,13);
            JFrame owner=new JFrame();
            IdeaListPopup popup=new IdeaListPopup(List.of(IdeaListPopup.Row.action("Find 查找",null,"Ctrl+F",null,()->{})),190,false,"");
            try {
                JButton anchor=new JButton("Open");owner.add(anchor);owner.setSize(400,240);owner.setVisible(true);
                popup.show(anchor,0,anchor.getHeight());
                var window=(JWindow)SwingUtilities.getWindowAncestor(popup);
                assertTrue(window.isShowing());
                if(SystemInfo.isWindows) {
                    assertTrue(window.isOpaque(),"Windows popup must retain an opaque surface for LCD text");
                    assertEquals(255,window.getBackground().getAlpha());
                    if (window.getShape() != null) assertRounded(window.getShape(), window.getWidth(), window.getHeight());
                    if (SystemInfo.isWindows_10_orLater)
                        assertEquals(Boolean.TRUE, window.getRootPane().getClientProperty(IdeaPopupWindow.SHAPED));
                    boolean cjkInstalled = java.util.Arrays.stream(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
                            .anyMatch(name -> name.equalsIgnoreCase("Microsoft YaHei UI") || name.equalsIgnoreCase("Microsoft YaHei") || name.equalsIgnoreCase("SimSun"));
                    if (cjkInstalled) assertEquals(-1,UIManager.getFont("defaultFont").canDisplayUpTo("Find 查找 Paste 复制"));
                }
                JList<?> list=(JList<?>)descendant(popup,JList.class);
                assertEquals(UIManager.getFont("defaultFont").getFamily(),list.getFont().getFamily());
                assertEquals(13,list.getFont().getSize());
                popup.setVisible(false);
                assertFalse(window.isDisplayable());
                SwingTheme.install(AppTheme.LIGHT,"#3574f0",Font.SANS_SERIF,14);
                assertEquals(14,UIManager.getFont("defaultFont").getSize());
            } finally {popup.setVisible(false);owner.dispose();}
        }).get(15,TimeUnit.SECONDS);
    }
    private static Component descendant(Container c,Class<?> type){for(Component child:c.getComponents()){if(type.isInstance(child))return child;if(child instanceof Container container){Component found=descendant(container,type);if(found!=null)return found;}}return null;}
}
