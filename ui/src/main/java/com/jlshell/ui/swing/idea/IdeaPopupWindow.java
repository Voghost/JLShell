package com.jlshell.ui.swing.idea;

import com.formdev.flatlaf.ui.FlatNativeWindowsLibrary;
import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.ui.swing.SwingTheme;
import com.jlshell.ui.swing.WindowsWindowCorners;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

/** Windows 保持不透明文字表面，在窗口边界裁出圆角；避免透明窗口使 LCD 文字退化。 */
final class IdeaPopupWindow extends ComponentAdapter {
    static final String SHAPED = "JLShell.shapedPopup";
    static final String NATIVE_BORDER = "JLShell.nativePopupBorder";
    private final JWindow window;
    private GraphicsConfiguration screen;
    private int width, height;

    private IdeaPopupWindow(JWindow window) { this.window = window; }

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
        var corners = new IdeaPopupWindow(window);
        if (corners.applyShape()) {
            window.addComponentListener(corners);
            window.addPropertyChangeListener("graphicsConfiguration", event -> SwingUtilities.invokeLater(corners::applyShape));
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

    @Override public void componentResized(ComponentEvent event) { applyShape(); }

    private boolean applyShape() {
        int w = window.getWidth(), h = window.getHeight();
        if (!window.isDisplayable() || w <= 0 || h <= 0) return false;
        var config = window.getGraphicsConfiguration();
        // pack 和切屏都可能重复派发相同尺寸的 resize 事件。
        if (screen == config && width == w && height == h) return true;
        var shape = IdeaPopupSurface.outline(0, w, h);
        boolean shaped = false;
        if (config.getDevice().isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
            try {
                window.setShape(shape);
                shaped = true;
            } catch (UnsupportedOperationException ignored) {
                // 部分远程显示驱动报告可用，但拒绝实际裁剪。继续尝试 Win32 窗口区域。
            }
        }
        if (!shaped && !WindowsWindowCorners.roundPopup(window, (int) shape.getArcWidth())) return false;
        width = w;
        height = h;
        screen = config;
        window.getRootPane().putClientProperty(SHAPED, true);
        return true;
    }
}
