package com.jlshell.ui.swing;

import com.jlshell.ui.theme.GlassStyle;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.Color;
import java.awt.Toolkit;
import java.awt.Window;
import java.util.Properties;
import javax.swing.UIManager;

/** AWT uses a layered HWND for per-pixel windows. Do not set whole-window opacity. */
final class WindowsWindowBackdrop {
    private static final String PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize";
    private static final int WCA_ACCENT_POLICY = 19;
    private static final int DISABLED = 0, BLUR = 3, ACRYLIC = 4;

    interface Composition extends StdCallLibrary {
        boolean SetWindowCompositionAttribute(Pointer hwnd, Pointer data);
    }

    // OpenJDK reads these once when creating the first per-pixel window. The D3D
    // painter synchronously reads back the full surface on the EDT, even for a
    // split-pane drag. Keep native acrylic, and leave opaque windows on D3D.
    static void configurePainter(Properties properties) {
        if (!Boolean.parseBoolean(properties.getProperty("sun.java2d.twp.forceopt"))) {
            properties.putIfAbsent("sun.java2d.twp.forcesw", "true");
        }
    }

    static boolean allowed() {
        return !Boolean.TRUE.equals(Toolkit.getDefaultToolkit().getDesktopProperty("win.highContrast.on"))
                && (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "EnableTransparency")
                || Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "EnableTransparency") != 0);
    }

    static boolean apply(Window window, boolean enabled, boolean light, int strength) {
        boolean active = false;
        try {
            boolean useGlass = enabled && allowed();
            if (window.isOpaque()) {
                if (!useGlass) return false;
                window.setBackground(new Color(0, true));
            }
            Pointer hwnd = Native.getWindowPointer(window);
            if (hwnd == null || Pointer.nativeValue(hwnd) == 0) return false;
            var api = Native.load("user32", Composition.class);
            if (useGlass) active = enable(api, hwnd, light, strength);
            if (!active) accent(api, hwnd, DISABLED, 0);
            return active;
        } finally {
            // Removing the accent alone leaves AWT painting to an alpha buffer.
            // Restore the opaque surface so LCD text works even without a restart.
            if (!active) restoreOpaque(window);
        }
    }

    static void restoreOpaque(Window window) {
        if (!window.isOpaque()) window.setBackground(new Color(UIManager.getColor("Panel.background").getRGB()));
    }

    static boolean enable(Composition api, Pointer hwnd, boolean light, int strength) {
        // ACCENT_POLICY uses AABBGGRR. Soft glass prefers untinted blur.
        if (strength == GlassStyle.SOFT) {
            return accent(api, hwnd, BLUR, 0)
                    || accent(api, hwnd, ACRYLIC, light ? 0x18FFFFFF : 0x18221F1E);
        }
        // Cool charcoal (#0b1620) limits washout over white windows. Keep the
        // foreground palette and the user's surface transparency independent.
        boolean strong = strength == GlassStyle.STRONG;
        int tint = light
                ? (strong ? 0x96FFFFFF : 0x40FFFFFF)
                : (strong ? 0xC020160B : 0xA420160B);
        return accent(api, hwnd, ACRYLIC, tint) || accent(api, hwnd, BLUR, 0);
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
