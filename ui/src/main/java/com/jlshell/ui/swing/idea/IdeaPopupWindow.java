package com.jlshell.ui.swing.idea;

import com.formdev.flatlaf.ui.FlatNativeWindowsLibrary;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.ui.swing.SwingTheme;
import javax.swing.JWindow;
import java.awt.Color;
import java.awt.GraphicsDevice;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

/** Windows 保持不透明文字表面，在窗口边界裁出圆角；避免透明窗口使 LCD 文字退化。 */
final class IdeaPopupWindow {
    static final String SHAPED = "JLShell.shapedPopup";
    static final String NATIVE_BORDER = "JLShell.nativePopupBorder";
    private IdeaPopupWindow() {}

    static boolean configure(JWindow window, boolean tooltip) {
        boolean alpha = !SystemInfo.isWindows && window.getGraphicsConfiguration().getDevice()
                .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
        window.setBackground(alpha ? new Color(0, true) : SwingTheme.color(tooltip ? "tooltip" : "popup"));
        window.getRootPane().putClientProperty("Window.shadow", SystemInfo.isWindows);
        return alpha;
    }

    /** 在 pack 后使用实际窗口大小。即使 DWM 接受圆角请求，远程桌面等环境也可能显示直角。 */
    static void decorate(JWindow window, boolean tooltip) {
        if (!SystemInfo.isWindows) return;
        if (applyShape(window)) {
            window.addComponentListener(new ComponentAdapter() {
                @Override public void componentResized(ComponentEvent event) {
                    applyShape(window);
                }
            });
            window.addPropertyChangeListener("graphicsConfiguration", event -> applyShape(window));
            return;
        }
        if (!SystemInfo.isWindows_11_orLater || !FlatNativeWindowsLibrary.isLoaded()) return;
        long hwnd = FlatNativeWindowsLibrary.getHWND(window);
        if (hwnd == 0) return;
        boolean rounded = FlatNativeWindowsLibrary.setWindowCornerPreference(hwnd, FlatNativeWindowsLibrary.DWMWCP_ROUND);
        if (rounded) {
            FlatNativeWindowsLibrary.dwmSetWindowAttributeCOLORREF(hwnd, FlatNativeWindowsLibrary.DWMWA_BORDER_COLOR,
                    SwingTheme.color(tooltip ? "tooltipBorder" : "popupBorder"));
            window.getRootPane().putClientProperty(NATIVE_BORDER, true);
        }
    }

    private static boolean applyShape(JWindow window) {
        if (!window.isDisplayable() || window.getWidth() <= 0 || window.getHeight() <= 0) return false;
        var device = window.getGraphicsConfiguration().getDevice();
        if (!device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) return false;
        try {
            window.setShape(IdeaPopupSurface.outline(0, window.getWidth(), window.getHeight()));
            window.getRootPane().putClientProperty(SHAPED, true);
            return true;
        } catch (UnsupportedOperationException ignored) {
            // 部分显示驱动报告支持窗口裁剪，但创建区域时仍会拒绝。
            return false;
        }
    }
}
