package com.jlshell.ui.swing;

import com.jlshell.ui.theme.GlassStyle;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.platform.win32.WinDef.HRGN;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.Color;
import java.awt.Toolkit;
import java.awt.Window;
import javax.swing.UIManager;

/** AWT uses a layered HWND for per-pixel windows. Do not set whole-window opacity. */
final class WindowsWindowBackdrop {
    private static final String PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize";
    private static final int WCA_ACCENT_POLICY = 19;
    private static final int DISABLED = 0, BLUR = 3, ACRYLIC = 4;

    interface Composition extends StdCallLibrary {
        boolean SetWindowCompositionAttribute(Pointer hwnd, Pointer data);
    }

    interface BlurBehind extends StdCallLibrary {
        int DwmEnableBlurBehindWindow(HWND hwnd, Pointer settings);
    }

    // The rounded material is independent of the rectangular accent. DWM
    // copies the region before SetWindowRgn takes ownership of it.
    static boolean mask(BlurBehind api, HWND hwnd, HRGN region) {
        int enable = 1, blurRegion = 2;
        try (var settings = new Memory(Native.POINTER_SIZE == 8 ? 24 : 16)) {
            settings.clear();
            settings.setInt(0, region == null ? enable : enable | blurRegion);
            settings.setInt(4, region == null ? 0 : 1);
            if (region != null) settings.setPointer(8, region.getPointer());
            return api.DwmEnableBlurBehindWindow(hwnd, settings) >= 0;
        }
    }

    private static class Dwm {
        static final BlurBehind API = Native.load("dwmapi", BlurBehind.class);
    }

    static boolean mask(HWND hwnd, HRGN region) {
        return mask(Dwm.API, hwnd, region);
    }

    private static boolean allowed() {
        return !Boolean.TRUE.equals(Toolkit.getDefaultToolkit().getDesktopProperty("win.highContrast.on"))
                && (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "EnableTransparency")
                || Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "EnableTransparency") != 0);
    }

    static boolean apply(Window window, boolean enabled, boolean rounded, boolean light, int strength) {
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
            active = configure(api, hwnd, useGlass, rounded, light, strength);
            return active;
        } finally {
            // Removing the accent alone leaves AWT painting to an alpha buffer.
            // Restore the opaque surface so LCD text works even without a restart.
            if (!active && !window.isOpaque()) {
                window.setBackground(new Color(UIManager.getColor("Panel.background").getRGB()));
            }
        }
    }

    static boolean configure(Composition api, Pointer hwnd, boolean enabled, boolean rounded,
                             boolean light, int strength) {
        // Acrylic and BLUR cover the entire HWND, even outside SetWindowRgn.
        // Clear any previous accent before the rounded region is installed.
        if (enabled && !rounded && enable(api, hwnd, light, strength)) return true;
        boolean cleared = accent(api, hwnd, DISABLED, 0);
        return enabled && rounded && cleared;
    }

    static boolean enable(Composition api, Pointer hwnd, boolean light, int strength) {
        // The terminal supplies the main tint. Acrylic requires a non-zero alpha (AABBGGRR).
        int tint = light ? 0x00FFFFFF : 0x00201815;
        if (strength == GlassStyle.SOFT) {
            return accent(api, hwnd, BLUR, 0) || accent(api, hwnd, ACRYLIC, 0x18000000 | tint);
        }
        int alpha = strength == GlassStyle.STRONG ? 0x96000000 : 0x40000000;
        return accent(api, hwnd, ACRYLIC, alpha | tint)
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
