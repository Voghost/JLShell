package com.jlshell.ui.swing;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.Toolkit;
import javax.swing.JFrame;

/** AWT uses a layered HWND for per-pixel windows. Do not set whole-window opacity. */
final class WindowsWindowBackdrop {
    private static final String PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize";
    private static final int WCA_ACCENT_POLICY = 19;
    private static final int DISABLED = 0, BLUR = 3, ACRYLIC = 4;

    interface Composition extends StdCallLibrary {
        boolean SetWindowCompositionAttribute(Pointer hwnd, Pointer data);
    }

    static boolean apply(JFrame frame, boolean enabled, boolean light) {
        if (!frame.isUndecorated() || frame.isOpaque()) return false;
        Pointer hwnd = Native.getWindowPointer(frame);
        if (hwnd == null || Pointer.nativeValue(hwnd) == 0) return false;
        var api = Native.load("user32", Composition.class);
        if (!enabled || Boolean.TRUE.equals(Toolkit.getDefaultToolkit().getDesktopProperty("win.highContrast.on"))
                || (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "EnableTransparency")
                && Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "EnableTransparency") == 0)) {
            accent(api, hwnd, DISABLED, 0);
            return false;
        }
        return enable(api, hwnd, light);
    }

    static boolean enable(Composition api, Pointer hwnd, boolean light) {
        // The terminal supplies the main tint. Acrylic requires a non-zero alpha (AABBGGRR).
        return accent(api, hwnd, ACRYLIC, light ? 0x30FFFFFF : 0x30201815)
                || accent(api, hwnd, BLUR, 0);
    }

    private static boolean accent(Composition api, Pointer hwnd, int state, int tint) {
        int word = Native.POINTER_SIZE;
        // ACCENT_POLICY = four DWORDs. WINDOWCOMPOSITIONATTRIBDATA = enum, pointer, SIZE_T.
        try (var policy = new Memory(16); var data = new Memory(3L * word)) {
            policy.clear();
            policy.setInt(0, state);
            policy.setInt(8, tint);
            data.clear();
            data.setInt(0, WCA_ACCENT_POLICY);
            data.setPointer(word, policy);
            data.setInt(2L * word, 16);
            return api.SetWindowCompositionAttribute(hwnd, data);
        }
    }
}
