package com.jlshell.ui.swing;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinUser.GUITHREADINFO;
import java.awt.*;
import java.util.Arrays;
import static com.sun.jna.platform.win32.WinUser.*;

/** One custom-caption drag on Windows monitors with different DPI. All placements use device pixels. */
final class WindowsCaptionDrag {
    private static final int MOVE = SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOOWNERZORDER;
    private final HWND handle;
    private final Screen[] screens;
    private final Point anchor;
    private final Dimension size;
    private final RECT rect = new RECT();
    private final POINT cursor;

    static WindowsCaptionDrag begin(Window window, Point anchor) {
        var devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
        if (devices.length < 2) return null;
        Screen[] screens = Arrays.stream(devices).map(Screen::of).toArray(Screen[]::new);
        for (Screen screen : screens) {
            if (screen.scale != screens[0].scale) return new WindowsCaptionDrag(window, anchor, screens);
        }
        return null;
    }

    private WindowsCaptionDrag(Window window, Point anchor, Screen[] screens) {
        this.screens = screens;
        this.anchor = anchor;
        size = window.getSize();
        handle = new HWND(Native.getWindowPointer(window));
        // A queued event may still belong to the previous DPI. Read the live pointer
        // only for a real mouse capture by this window, never for dispatched events.
        var info = new GUITHREADINFO();
        info.cbSize = info.size();
        cursor = User32.INSTANCE.GetGUIThreadInfo(0, info) && handle.equals(info.hwndCapture) ? new POINT() : null;
    }

    boolean move(Point eventLocation) {
        var api = User32.INSTANCE;
        if (!api.GetWindowRect(handle, rect)) return false;
        Screen current = monitor(screens, rect.toRectangle(), screens[0]);
        Point pointer = cursor != null && api.GetCursorPos(cursor)
                ? new Point(cursor.x, cursor.y) : current.physical(eventLocation);
        var placement = placement(screens, current, pointer, anchor, size);
        if (!place(placement.initial)) return false;
        // WM_DPICHANGED can replace the whole rectangle during SetWindowPos.
        // Correct the grab point once, after Windows has applied the new size.
        var after = placement.afterDpiChange;
        if (after != null && api.GetWindowRect(handle, rect)
                && Math.abs(rect.right - rect.left - after.width) <= 1) return place(after);
        return true;
    }

    private boolean place(Rectangle bounds) {
        return (bounds.x == rect.left && bounds.y == rect.top)
                || User32.INSTANCE.SetWindowPos(handle, null, bounds.x, bounds.y, 0, 0, MOVE);
    }

    record Placement(Rectangle initial, Rectangle afterDpiChange) {}

    static Placement placement(Screen[] screens, Screen current, Point pointer, Point anchor, Dimension size) {
        var target = current.at(pointer, anchor, size);
        Screen next = monitor(screens, target, current);
        if (current.scale == next.scale) return new Placement(target, null);
        var adjusted = next.at(pointer, anchor, size);
        if (monitor(screens, adjusted, next) == current) {
            // Near a seam each scaled rectangle can belong to the opposite screen.
            // Use the nearer stable position so a stationary pointer cannot toggle DPI.
            var stay = current.atEdge(target, next);
            var cross = next.atEdge(adjusted, current);
            if (stay.getLocation().distanceSq(target.x, target.y) <= cross.getLocation().distanceSq(adjusted.x, adjusted.y))
                return new Placement(stay, null);
            adjusted = cross;
        }
        return new Placement(target, adjusted);
    }

    private static Screen monitor(Screen[] screens, Rectangle window, Screen current) {
        long best = current.overlap(window);
        for (Screen other : screens) {
            long area = other.overlap(window);
            if (area > best) {
                current = other;
                best = area;
            }
        }
        return current;
    }

    record Screen(Rectangle bounds, double scale) {
        static Screen of(GraphicsDevice device) {
            var gc = device.getDefaultConfiguration();
            var bounds = gc.getBounds();
            double scale = gc.getDefaultTransform().getScaleX();
            // Windows keeps monitor origins in virtual desktop pixels, even at fractional DPI.
            bounds.setSize((int) Math.round(bounds.width * scale), (int) Math.round(bounds.height * scale));
            return new Screen(bounds, scale);
        }

        Point physical(Point p) {
            return new Point(bounds.x + pixels(p.x - bounds.x), bounds.y + pixels(p.y - bounds.y));
        }

        private int pixels(int logical) {
            return (int) Math.round(logical * scale);
        }

        Rectangle at(Point pointer, Point anchor, Dimension size) {
            return new Rectangle(pointer.x - pixels(anchor.x), pointer.y - pixels(anchor.y),
                    pixels(size.width), pixels(size.height));
        }

        long overlap(Rectangle window) {
            var common = bounds.intersection(window);
            return common.isEmpty() ? 0 : (long) common.width * common.height;
        }

        Rectangle atEdge(Rectangle window, Screen other) {
            var r = new Rectangle(window);
            Rectangle b = other.bounds;
            if (bounds.x + bounds.width <= b.x) r.x = bounds.x + bounds.width - r.width / 2 - 1;
            if (bounds.x >= b.x + b.width) r.x = bounds.x - r.width / 2 + 1;
            if (bounds.y + bounds.height <= b.y) r.y = bounds.y + bounds.height - r.height / 2 - 1;
            if (bounds.y >= b.y + b.height) r.y = bounds.y - r.height / 2 + 1;
            return r;
        }
    }
}
