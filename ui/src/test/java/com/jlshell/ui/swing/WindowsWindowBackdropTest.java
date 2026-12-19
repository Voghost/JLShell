package com.jlshell.ui.swing;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WindowsWindowBackdropTest {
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
            if (state == 4) assertNotEquals(0, policy.getInt(8) >>> 24);
            return state == 3;
        };
        assertTrue(WindowsWindowBackdrop.enable(api, handle, false));
        assertEquals(List.of(4, 3), states);
        assertFalse(WindowsWindowBackdrop.enable((window, data) -> false, handle, true));
    }
}
