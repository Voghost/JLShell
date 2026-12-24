package com.jlshell.ui.swing;

import com.jlshell.ui.theme.GlassStyle;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WindowsWindowBackdropTest {
    @Test void transparentPainterRespectsRuntimeOverridesAndLeavesOpaquePipelineAlone() {
        var defaults = new java.util.Properties();
        WindowsWindowBackdrop.configurePainter(defaults);
        assertEquals("true", defaults.getProperty("sun.java2d.twp.forcesw"));
        assertNull(defaults.getProperty("sun.java2d.d3d"));

        var optOut = new java.util.Properties();
        optOut.setProperty("sun.java2d.twp.forcesw", "false");
        WindowsWindowBackdrop.configurePainter(optOut);
        assertEquals("false", optOut.getProperty("sun.java2d.twp.forcesw"));

        var accelerated = new java.util.Properties();
        accelerated.setProperty("sun.java2d.twp.forceopt", "true");
        WindowsWindowBackdrop.configurePainter(accelerated);
        assertNull(accelerated.getProperty("sun.java2d.twp.forcesw"));
    }

    @Test void sendsAlignedAccentPolicyAndFallsBackWhenAcrylicIsUnavailable() {
        var handle = Pointer.createConstant(42);
        var states = new ArrayList<Integer>();
        WindowsWindowBackdrop.Composition api = (hwnd, data) -> {
            assertEquals(handle, hwnd);
            assertEquals(19, data.getInt(0));
            assertEquals(16, data.getInt(2L * Native.POINTER_SIZE));
            var policy = data.getPointer(Native.POINTER_SIZE);
            int state = policy.getInt(0);
            states.add(state);
            if (state == 4) assertEquals(0xA420160B, policy.getInt(8));
            return state == 3;
        };
        assertTrue(WindowsWindowBackdrop.enable(api, handle, false, GlassStyle.STANDARD));
        assertEquals(List.of(4, 3), states);
        assertTrue(WindowsWindowBackdrop.enable((window, data) -> {
            var policy = data.getPointer(Native.POINTER_SIZE);
            assertEquals(4, policy.getInt(0));
            assertEquals(0x40FFFFFF, policy.getInt(8));
            return true;
        }, handle, true, GlassStyle.STANDARD));
        assertFalse(WindowsWindowBackdrop.enable((window, data) -> false, handle, true, GlassStyle.STANDARD));
    }

    @Test void intensityChangesTheMaterialAndHandlesUnavailableBlur() {
        var handle = Pointer.createConstant(42);
        var states = new ArrayList<Integer>();
        WindowsWindowBackdrop.Composition api = (hwnd, data) -> {
            var policy = data.getPointer(Native.POINTER_SIZE);
            states.add(policy.getInt(0));
            states.add(policy.getInt(8));
            return policy.getInt(0) == 4;
        };
        assertTrue(WindowsWindowBackdrop.enable(api, handle, false, GlassStyle.SOFT));
        assertTrue(WindowsWindowBackdrop.enable(api, handle, true, GlassStyle.SOFT));
        assertTrue(WindowsWindowBackdrop.enable(api, handle, false, GlassStyle.STRONG));
        assertTrue(WindowsWindowBackdrop.enable(api, handle, true, GlassStyle.STRONG));
        assertEquals(List.of(3, 0, 4, 0x18221F1E, 3, 0, 4, 0x18FFFFFF,
                4, 0xC020160B, 4, 0x96FFFFFF), states);
    }
}
