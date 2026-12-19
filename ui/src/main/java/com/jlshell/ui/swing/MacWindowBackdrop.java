package com.jlshell.ui.swing;

import com.sun.jna.Pointer;
import java.util.concurrent.CompletableFuture;

import static com.jlshell.ui.swing.MacApplicationMenu.Cocoa.*;

/** AppKit owns the blur. All native handles are resolved and used on its main thread. */
final class MacWindowBackdrop {
    private long windowNumber;
    private static final String ID = "com.jlshell.terminal.backdrop";

    CompletableFuture<Boolean> apply(String title, boolean enabled, boolean light) {
        return submit(() -> {
            Pointer window = findWindow(title);
            if (window == null) return false;
            windowNumber = number(window, "windowNumber");
            Pointer content = send(window, "contentView");
            Pointer parent = send(content, "superview");
            if (parent == null) return false;
            Pointer children = send(parent, "subviews");
            Pointer material = null;
            for (long i = 0, size = number(children, "count"); i < size; i++) {
                Pointer view = send(children, "objectAtIndex:", i);
                if (ID.equals(text(send(view, "identifier")))) {
                    material = view;
                    break;
                }
            }
            if (!enabled || number(send(type("NSWorkspace"), "sharedWorkspace"),
                    "accessibilityDisplayShouldReduceTransparency") != 0) {
                if (material != null) send(material, "removeFromSuperview");
                return false;
            }
            if (material == null) {
                material = send(type("NSVisualEffectView"), "new");
                if (material == null) return false;
                send(material, "setIdentifier:", string(ID));
                // KVC preserves NSRect by value on both Intel and Apple Silicon.
                send(material, "setValue:forKey:", send(content, "valueForKey:", string("frame")), string("frame"));
                send(material, "setAutoresizingMask:", 18L); // width + height
                send(material, "setBlendingMode:", 0L); // behind window
                send(material, "setState:", 1L); // active even when another app has focus
                send(material, "setMaterial:", 21L); // under-window background
                send(parent, "addSubview:positioned:relativeTo:", material, -1L, content);
                send(material, "release");
            }
            send(material, "setAppearance:", send(type("NSAppearance"), "appearanceNamed:",
                    string(light ? "NSAppearanceNameAqua" : "NSAppearanceNameDarkAqua")));
            return true;
        });
    }

    private Pointer findWindow(String title) {
        Pointer app = send(type("NSApplication"), "sharedApplication");
        Pointer windows = send(app, "windows");
        Pointer match = null;
        for (long i = 0, count = number(windows, "count"); i < count; i++) {
            Pointer window = send(windows, "objectAtIndex:", i);
            if (windowNumber != 0) {
                if (number(window, "windowNumber") == windowNumber) return window;
            } else if (title.equals(text(send(window, "title")))) {
                if (match != null) return null;
                match = window;
            }
        }
        return match;
    }
}
