package com.jlshell.ui.swing;

import com.jlshell.ui.swing.WindowsCaptionDrag.Screen;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WindowsCaptionDragTest {
    private final Screen main = new Screen(new Rectangle(0, 0, 3840, 2160), 1.25);
    private final Screen left = new Screen(new Rectangle(-2560, 716, 2560, 1440), 1);
    private final Screen[] screens = {main, left};
    private final Dimension size = new Dimension(1000, 480);

    @Test void logicalMouseCoordinatesOnBothMonitorsMapToTheSamePhysicalPoint() {
        assertEquals(new Point(-100, 1160), main.physical(new Point(-80, 928)));
        assertEquals(new Point(-100, 1160), left.physical(new Point(-100, 1160)));
        var above = new Screen(new Rectangle(-400, -2160, 3840, 2160), 1.5);
        assertEquals(new Point(-100, -1260), above.physical(new Point(-200, -1560)));
    }

    @Test void headerAnchorStaysUnderPointerInBothDirections() {
        var anchor = new Point(500, 18);
        var outward = WindowsCaptionDrag.placement(screens, main, new Point(-15, 1160), anchor, size);
        assertEquals(new Rectangle(-640, 1137, 1250, 600), outward.initial());
        assertEquals(new Rectangle(-515, 1142, 1000, 480), outward.afterDpiChange());
        var back = WindowsCaptionDrag.placement(screens, left, new Point(53, 1160), anchor, size);
        assertEquals(new Rectangle(-447, 1142, 1000, 480), back.initial());
        assertEquals(new Rectangle(-572, 1137, 1250, 600), back.afterDpiChange());
    }

    @Test void crossingWithJustThePointerDoesNotChangeTheWindowsScale() {
        var anchor = new Point(200, 18);
        var move = WindowsCaptionDrag.placement(screens, main, new Point(-25, 1160), anchor, size);
        assertEquals(new Rectangle(-275, 1137, 1250, 600), move.initial());
        assertNull(move.afterDpiChange());
    }

    @Test void stationaryPointerNearTheSeamDoesNotRepeatedlySwitchDpi() {
        var anchor = new Point(800, 18);
        for (int x = 290; x <= 385; x++) {
            var cursor = new Point(x, 1160);
            for (var from : screens) {
                var move = WindowsCaptionDrag.placement(screens, from, cursor, anchor, size);
                var end = move.afterDpiChange() == null ? move.initial() : move.afterDpiChange();
                Screen destination = end.width == 1000 ? left : main;
                assertTrue(destination.overlap(end) >= (long) end.width * end.height / 2);
                assertEquals(cursor.y, end.y + (int) Math.round(anchor.y * destination.scale()));
                assertTrue(Math.abs(cursor.x - end.x - anchor.x * destination.scale()) <= 39);
                var repeat = WindowsCaptionDrag.placement(screens, destination, cursor, anchor, size);
                assertEquals(end, repeat.initial());
                assertNull(repeat.afterDpiChange());
            }
        }
    }
}
