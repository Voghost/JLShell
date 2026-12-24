package com.jlshell.ui.swing;

import com.formdev.flatlaf.ui.FlatNativeWindowBorder;
import com.formdev.flatlaf.util.SystemInfo;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.platform.win32.WinUser;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.util.Locale;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;

/** Decide once, before creating the first peer. Changing decorations later would dispose live sessions. */
enum WindowsFrameMode {
    STANDARD, REMOTE_SESSION, SOFTWARE_RENDERING, LIMITED_DESKTOP, VIRTUAL_MACHINE, PROBE_FAILED;

    private static final String BIOS = "HARDWARE\\DESCRIPTION\\System\\BIOS";
    private static final WindowsFrameMode CURRENT = detect();

    static boolean useSolidFrame() {
        return CURRENT != STANDARD;
    }

    private static WindowsFrameMode detect() {
        if (!SystemInfo.isWindows_10_orLater || SystemInfo.isWindows_11_orLater
                || GraphicsEnvironment.isHeadless()) return STANDARD;
        try {
            var device = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
            var toolkit = Toolkit.getDefaultToolkit();
            var mode = select(User32.INSTANCE.GetSystemMetrics(WinUser.SM_REMOTESESSION) != 0,
                    device.getDefaultConfiguration().getImageCapabilities().isAccelerated(),
                    FlatNativeWindowBorder.isSupported()
                            && device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)
                            && !Boolean.FALSE.equals(toolkit.getDesktopProperty("win.xpstyle.themeActive"))
                            && !Boolean.TRUE.equals(toolkit.getDesktopProperty("win.highContrast.on")),
                    () -> biosString("SystemManufacturer") + " " + biosString("SystemProductName"));
            LoggerFactory.getLogger(WindowsFrameMode.class).info("Windows 10 window mode: {}", mode);
            return mode;
        } catch (LinkageError | RuntimeException unavailable) {
            LoggerFactory.getLogger(WindowsFrameMode.class).warn("Using a solid Swing frame: display probe unavailable", unavailable);
            return PROBE_FAILED;
        }
    }

    private static String biosString(String key) {
        return Advapi32Util.registryValueExists(WinReg.HKEY_LOCAL_MACHINE, BIOS, key)
                ? Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, BIOS, key) : "";
    }

    static WindowsFrameMode select(boolean remote, boolean accelerated, boolean desktopEffects,
                                   Supplier<String> platform) {
        if (remote) return REMOTE_SESSION;
        if (!accelerated) return SOFTWARE_RENDERING;
        if (!desktopEffects) return LIMITED_DESKTOP;
        // A guest may advertise Direct3D even though its virtual display driver paints a native caption.
        String model = platform.get().toLowerCase(Locale.ROOT);
        if (model.contains("vmware") || model.contains("virtualbox") || model.contains("virtual machine")
                || model.contains("parallels") || model.contains("qemu") || model.contains("kvm")
                || model.contains("xen hvm") || model.contains("bhyve")) return VIRTUAL_MACHINE;
        return STANDARD;
    }
}
