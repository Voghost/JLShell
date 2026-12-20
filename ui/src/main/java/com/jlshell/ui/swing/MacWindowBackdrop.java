package com.jlshell.ui.swing;

import com.jlshell.ui.theme.GlassStyle;
import com.sun.jna.Pointer;
import java.util.concurrent.CompletableFuture;

import static com.jlshell.ui.swing.MacApplicationMenu.Cocoa.*;

/** AppKit owns the blur. All native handles are resolved and used on its main thread. */
final class MacWindowBackdrop {
    private long windowNumber;
    private static final String ID = "com.jlshell.terminal.backdrop";

    CompletableFuture<Boolean> apply(String title, boolean enabled, boolean light, int strength) {
        return submit(() -> {
            Pointer window = findWindow(title);
            if (window == null) return false;
            windowNumber = number(window, "windowNumber");
            Pointer content = send(window, "contentView");
            Pointer parent = send(content, "superview");
            if (parent == null) return false;
            Pointer children = send(parent, "subviews");
            Pointer material = null;
            boolean contentFound = false;
            for (long i = 0, size = number(children, "count"); i < size; i++) {
                Pointer view = send(children, "objectAtIndex:", i);
                if (content.equals(view)) contentFound = true;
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
            // Reparenting can preserve the view but move it above the AWT layer.
            if (material != null && contentFound) {
                send(material, "removeFromSuperview");
                material = null;
            }
            boolean install = material == null;
            if (install) {
                material = send(type("NSVisualEffectView"), "new");
                if (material == null) return false;
                send(material, "setIdentifier:", string(ID));
            }
            // Reassert the native state after the window becomes key again. KVC
            // preserves NSRect by value on both Intel and Apple Silicon.
            send(material, "setValue:forKey:", send(content, "valueForKey:", string("frame")), string("frame"));
            send(material, "setAutoresizingMask:", 18L); // width + height
            send(material, "setHidden:", 0L);
            send(material, "setBlendingMode:", 0L); // behind window
            send(material, "setState:", 1L); // active even when another app has focus
            // AppKit controls the blur kernel. Use semantic materials with
            // increasing diffusion, keeping Popover as the standard treatment.
            send(material, "setMaterial:", switch (strength) {
                case GlassStyle.SOFT -> 13L; // NSVisualEffectMaterialHUDWindow
                case GlassStyle.STRONG -> 7L; // NSVisualEffectMaterialSidebar
                default -> 6L; // NSVisualEffectMaterialPopover
            });
            send(material, "setAppearance:", send(type("NSAppearance"), "appearanceNamed:",
                    string(light ? "NSAppearanceNameAqua" : "NSAppearanceNameDarkAqua")));
            if (install) {
                send(parent, "addSubview:positioned:relativeTo:", material, -1L, content);
                send(material, "release");
            }
            send(material, "setNeedsDisplay:", 1L);
            return true;
        });
    }

    private Pointer findWindow(String title) {
        Pointer app = send(type("NSApplication"), "sharedApplication");
        Pointer windows = send(app, "windows");
        Pointer match = null;
        boolean ambiguous = false;
        for (long i = 0, count = number(windows, "count"); i < count; i++) {
            Pointer window = send(windows, "objectAtIndex:", i);
            if (windowNumber != 0 && number(window, "windowNumber") == windowNumber) return window;
            if (title != null && !title.isBlank() && title.equals(text(send(window, "title")))) {
                if (match != null) ambiguous = true;
                match = window;
            }
        }
        return ambiguous ? null : match;
    }
}
