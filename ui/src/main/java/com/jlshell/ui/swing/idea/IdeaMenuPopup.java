package com.jlshell.ui.swing.idea;

import com.formdev.flatlaf.FlatClientProperties;
import com.jlshell.ui.swing.MenuGlass;
import com.jlshell.ui.swing.SwingTheme;
import java.awt.*;
import java.util.Arrays;
import java.util.List;
import javax.swing.*;
import javax.swing.border.Border;

/** Keep JPopupMenu's original parent, menu selection path, shortcuts and dismissal behavior. */
final class IdeaMenuPopup extends Popup {
    private final Popup delegate;
    private final JPopupMenu menu;
    private final Border original;
    private final Border glass;
    private final List<JComponent> opaqueItems;
    private final boolean roundCorners;
    private JWindow shapedPopup;

    static Popup create(PopupFactory factory, Component owner, JPopupMenu menu, int x, int y) {
        if (!menu.isBorderPainted() || Arrays.stream(menu.getComponents()).noneMatch(JMenuItem.class::isInstance)) {
            return factory.getPopup(owner, menu, x, y);
        }
        var bounds = new Rectangle(new Point(x, y), menu.getPreferredSize());
        var texture = MenuGlass.backdrop(owner, bounds, 0, menu.getBackground());
        boolean plugin = MenuGlass.windowsPluginMenu(owner);
        // Lightweight menus share the layered frame's ARGB target. Use FlatLaf's native
        // popup path without reparenting the menu or changing the plugin's own menu UI.
        String key = FlatClientProperties.POPUP_FORCE_HEAVY_WEIGHT;
        boolean force = plugin && MenuGlass.needsOpaquePopup(owner) && menu.getClientProperty(key) == null
                && (!(owner instanceof JComponent c) || c.getClientProperty(key) == null)
                && Arrays.stream(menu.getComponents()).allMatch(c -> c instanceof MenuElement
                        || c instanceof JSeparator || c instanceof JLabel || c instanceof JScrollBar && !c.isFocusable());
        // JDK considers even a hidden scrollbar a reason to focus a heavyweight menu.
        // Preserve focus in the editor, but leave menus with embedded inputs alone.
        boolean keepFocus = force && menu.isFocusable();
        Popup popup;
        if (force) menu.putClientProperty(key, true);
        if (keepFocus) menu.setFocusable(false);
        try {
            popup = factory.getPopup(owner, menu, x, y);
        } finally {
            if (keepFocus) menu.setFocusable(true);
            if (force) menu.putClientProperty(key, null);
        }
        return texture == null && !plugin ? popup : new IdeaMenuPopup(popup, menu, texture, plugin, force);
    }

    private IdeaMenuPopup(Popup delegate, JPopupMenu menu, TexturePaint texture, boolean plugin, boolean force) {
        roundCorners = force && Boolean.FALSE.equals(menu.getClientProperty(FlatClientProperties.POPUP_DROP_SHADOW_PAINTED));
        this.delegate = delegate;
        this.menu = menu;
        original = menu.getBorder();
        Border background = texture == null ? original : new GlassBorder(menu.getInsets(), texture);
        glass = plugin ? new TextBorder(menu.getInsets(), background) : background;
        opaqueItems = texture == null ? List.of() : Arrays.stream(menu.getComponents())
                .filter(c -> c instanceof JMenuItem || c instanceof JSeparator)
                .map(JComponent.class::cast).filter(JComponent::isOpaque).toList();
    }

    @Override public void show() {
        try {
            menu.setBorder(glass);
            opaqueItems.forEach(item -> item.setOpaque(false));
            if (roundCorners) roundPopup();
            delegate.show();
        } catch (RuntimeException | Error failure) {
            restore();
            throw failure;
        }
    }

    @Override public void hide() {
        try {
            delegate.hide();
        } finally {
            restore();
        }
    }

    // FlatLaf skips native rounding when a custom popup paints its own shadow.
    // Keep explicit rounded corners on the opaque popup and release the shape before reuse.
    private void roundPopup() {
        if (!(menu.getClientProperty(FlatClientProperties.POPUP_BORDER_CORNER_RADIUS) instanceof Integer radius)
                || radius <= 0 || !(SwingUtilities.getWindowAncestor(menu) instanceof JWindow w)
                || w.getType() != Window.Type.POPUP || !w.isOpaque() || w.getShape() != null
                || w.getWidth() <= 0 || w.getHeight() <= 0) return;
        try {
            w.setShape(new java.awt.geom.RoundRectangle2D.Double(0, 0, w.getWidth(), w.getHeight(),
                    radius * 2.0, radius * 2.0));
            shapedPopup = w;
        } catch (UnsupportedOperationException ignored) {
            // Remote and basic display drivers can lack support for shaped windows.
        }
    }

    private void restore() {
        if (shapedPopup != null) {
            shapedPopup.setShape(null);
            shapedPopup = null;
        }
        if (menu.getBorder() == glass) menu.setBorder(original);
        opaqueItems.forEach(item -> item.setOpaque(true));
    }

    // Swing passes this graphics context to paintChildren immediately after painting the border.
    // Custom menu rows using drawString directly then inherit the system text settings.
    private record TextBorder(Insets insets, Border delegate) implements Border {
        @Override public Insets getBorderInsets(Component c) { return (Insets) insets.clone(); }
        @Override public boolean isBorderOpaque() { return delegate != null && delegate.isBorderOpaque(); }
        @Override public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
            if (delegate != null) delegate.paintBorder(c, g, x, y, width, height);
            if (g instanceof Graphics2D g2 && !((JComponent)c).isPaintingForPrint()) MenuGlass.applyTextHints(g2);
        }
    }

    // A border paints after a plugin's custom background and before its children. It lets
    // the plugin keep its own renderer, padding, checkmarks and selection highlights.
    private record GlassBorder(Insets insets, TexturePaint texture) implements Border {
        @Override public Insets getBorderInsets(Component c) { return (Insets) insets.clone(); }
        @Override public boolean isBorderOpaque() { return false; }
        @Override public void paintBorder(Component c, Graphics graphics, int x, int y, int width, int height) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.setPaint(texture);
                g.fillRoundRect(x, y, width, height, 14, 14);
                Color edge = SwingTheme.color("popupBorder");
                if (edge != null) {
                    g.setColor(edge);
                    g.drawRoundRect(x, y, width - 1, height - 1, 14, 14);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
