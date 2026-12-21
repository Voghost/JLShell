package com.jlshell.ui.swing;

import com.jlshell.ui.theme.GlassStyle;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.WinDef.HRGN;
import com.sun.jna.platform.win32.WinDef.HWND;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WindowsWindowBackdropTest {
    @Test void restoringAWindowDisablesRectangularAccentForEveryStrengthAndTheme() {
        var handle = Pointer.createConstant(42);
        for (boolean light : new boolean[]{false, true}) {
            for (int strength : new int[]{GlassStyle.SOFT, GlassStyle.STANDARD, GlassStyle.STRONG}) {
                var states = new ArrayList<Integer>();
                WindowsWindowBackdrop.Composition api = (hwnd, data) -> {
                    states.add(data.getPointer(Native.POINTER_SIZE).getInt(0));
                    return true;
                };
                assertTrue(WindowsWindowBackdrop.configure(api, handle, true, true, light, strength));
                assertTrue(WindowsWindowBackdrop.configure(api, handle, true, false, light, strength));
                assertTrue(WindowsWindowBackdrop.configure(api, handle, true, true, light, strength));
                assertFalse(WindowsWindowBackdrop.configure(api, handle, false, true, light, strength));
                assertEquals(List.of(0, strength == GlassStyle.SOFT ? 3 : 4, 0, 0), states);
            }
        }
    }

    @Test void passesTheRoundedRegionToDwmAndClearsItOnRestore() {
        var window = new HWND(Pointer.createConstant(41));
        var region = new HRGN();
        region.setPointer(Pointer.createConstant(42));
        assertTrue(WindowsWindowBackdrop.mask((hwnd, data) -> {
            assertEquals(window, hwnd);
            assertEquals(3, data.getInt(0));
            assertEquals(1, data.getInt(4));
            assertEquals(region.getPointer(), data.getPointer(8));
            assertEquals(0, data.getInt(8 + Native.POINTER_SIZE));
            return 0;
        }, window, region));
        assertTrue(WindowsWindowBackdrop.mask((hwnd, data) -> {
            assertEquals(1, data.getInt(0));
            assertEquals(0, data.getInt(4));
            assertNull(data.getPointer(8));
            return 0;
        }, window, null));
        assertFalse(WindowsWindowBackdrop.mask((hwnd, data) -> -1, window, region));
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
            if (state == 4) assertEquals(0x40201815, policy.getInt(8));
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
        assertTrue(WindowsWindowBackdrop.enable(api, handle, true, GlassStyle.STRONG));
        assertEquals(List.of(3, 0, 4, 0x18201815, 4, 0x96FFFFFF), states);
    }
}
