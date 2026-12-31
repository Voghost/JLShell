package com.jlshell.ui.swing;

import com.sun.jna.Memory;
import com.sun.jna.platform.win32.WinDef.RECT;
import java.awt.*;
import javax.accessibility.AccessibleContext;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static com.jlshell.ui.swing.WindowsSnapSupport.*;
import static com.sun.jna.platform.win32.WinUser.*;
import static org.junit.jupiter.api.Assertions.*;

class WindowsSnapSupportTest {
    private final Rectangle gap = new Rectangle(410, 1, 458, 34);
    private final Rectangle button = new Rectangle(1101, 0, 44, 30);

    @Test void workbenchIsResizableWithoutLosingWindowStateOrOtherAwtFlags() {
        int styles = WS_POPUP | WS_SYSMENU | WS_VISIBLE | WS_CLIPCHILDREN | WS_MAXIMIZE;
        int adjusted = snapStyle(styles);
        assertEquals(0, adjusted & WS_POPUP);
        assertEquals(styles & ~WS_POPUP, adjusted & styles);
        int required = WS_CAPTION | WS_SYSMENU | WS_THICKFRAME | WS_MAXIMIZEBOX | WS_MINIMIZEBOX;
        assertEquals(required, adjusted & required);
        assertEquals(adjusted, snapStyle(adjusted));
    }

    @Test void resizeStripMenusWindowButtonsAndCaptionDoNotOverlapAtFractionalDpi() {
        for (double scale : new double[] {1, 1.25, 1.5, 1.75, 2}) {
            var normal = new Layout(gap, button, scale, false, true);
            var maximized = new Layout(gap, button, scale, true, true);
            var disabled = new Layout(gap, button, scale, false, false);
            int x = (int) Math.round(gap.x * scale), y = (int) Math.round(16 * scale);
            assertEquals(CLIENT, normal.hit(x - 1, y));
            assertEquals(CAPTION, normal.hit(x, y));
            assertEquals(CLIENT, normal.hit((int) Math.round(gap.getMaxX() * scale), y));
            assertEquals(CLIENT, normal.hit(x, 3));
            assertEquals(CAPTION, maximized.hit(x, 3));
            assertEquals(CLIENT, maximized.hit(x, (int) Math.round(gap.getMaxY() * scale)));
            int left = (int) Math.round(button.x * scale), right = (int) Math.round(button.getMaxX() * scale);
            assertEquals(CLIENT, normal.hit(left - 1, y));
            assertEquals(MAX_BUTTON, normal.hit(left, y));
            assertEquals(MAX_BUTTON, maximized.hit(right - 1, y));
            assertEquals(CLIENT, normal.hit(right, y));
            assertEquals(CLIENT, disabled.hit(left, y));
            assertEquals(CLIENT, disabled.hit(x, y));
            assertEquals(CLIENT, new Layout(gap, new Rectangle(), scale, false, true).hit(left, y));
        }
    }

    @Test void focusModeKeepsTheSessionSelectorClickableWhenItMovesIntoTheCaption() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel header = new JPanel(new BorderLayout());
            JPanel left = new JPanel(), right = new JPanel(), focus = new JPanel();
            left.setPreferredSize(new Dimension(200, 30));
            right.setPreferredSize(new Dimension(150, 30));
            var session = new JButton();
            focus.add(session);
            header.add(left, BorderLayout.WEST);
            header.add(right, BorderLayout.EAST);
            header.add(focus, BorderLayout.CENTER);
            header.setSize(900, 34);
            header.doLayout();
            session.setBounds(2, 0, 140, 30);
            assertEquals(new Rectangle(342, 0, 408, 34), dragArea(header));
            focus.setVisible(false);
            assertEquals(new Rectangle(200, 0, 550, 34), dragArea(header));
        });
    }

    @Test void maximizeAndRestoreUseTheActualVisibleButtonRatherThanADivisionOfTitleWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var title = new JPanel();
            var group = new JPanel();
            title.add(group);
            for (var name : new String[] {"Iconify", "Maximize", "Restore", "Close"}) {
                var b = new JButton();
                b.putClientProperty(AccessibleContext.ACCESSIBLE_NAME_PROPERTY, name);
                group.add(b);
            }
            group.getComponent(2).setVisible(false);
            assertSame(group.getComponent(1), maximizeButton(title));
            group.getComponent(1).setVisible(false);
            group.getComponent(2).setVisible(true);
            assertSame(group.getComponent(2), maximizeButton(title));
            group.setVisible(false);
            assertNull(maximizeButton(title));
        });
    }

    @Test void nativeCoordinatesAreSignedAndRelativeToTheWindowOnTheCurrentScreen() {
        int packed = (-378 << 16) | (-1640 & 0xffff);
        assertEquals(new Point(560, 22), localPoint(packed, -2200, -400));
        assertEquals(new Point(400, 25), localPoint((225 << 16) | 4240, 3840, 200));
    }

    @Test void maximizationHonorsTaskbarOnASecondaryDisplayAndPreservesAwtTrackingLimits() {
        var monitor = new RECT();
        monitor.left = -2560;
        monitor.top = -800;
        monitor.bottom = 640;
        var work = new RECT();
        work.left = -2500;
        work.top = -760;
        work.bottom = 640;
        try (var minMax = new Memory(10 * Integer.BYTES)) {
            minMax.write(0, new int[] {0, 0, 2580, 1460, -10, -10, 500, 360, 5000, 4000}, 0, 10);
            writeMaximizedBounds(minMax, monitor, work);
            assertArrayEquals(new int[] {0, 0, 2500, 1400, 60, 40, 500, 360, 5000, 4000},
                    minMax.getIntArray(0, 10));
        }
    }
}
