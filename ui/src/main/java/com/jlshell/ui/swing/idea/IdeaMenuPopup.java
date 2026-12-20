package com.jlshell.ui.swing.idea;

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

    static Popup create(PopupFactory factory, Component owner, JPopupMenu menu, int x, int y) {
        if (!menu.isBorderPainted() || Arrays.stream(menu.getComponents()).noneMatch(JMenuItem.class::isInstance)) {
            return factory.getPopup(owner, menu, x, y);
        }
        var bounds = new Rectangle(new Point(x, y), menu.getPreferredSize());
        var texture = MenuGlass.backdrop(owner, bounds, 0, menu.getBackground());
        Popup popup = factory.getPopup(owner, menu, x, y);
        return texture == null ? popup : new IdeaMenuPopup(popup, menu, texture);
    }

    private IdeaMenuPopup(Popup delegate, JPopupMenu menu, TexturePaint texture) {
        this.delegate = delegate;
        this.menu = menu;
        original = menu.getBorder();
        glass = new GlassBorder(menu.getInsets(), texture);
        opaqueItems = Arrays.stream(menu.getComponents())
                .filter(c -> c instanceof JMenuItem || c instanceof JSeparator)
                .map(JComponent.class::cast).filter(JComponent::isOpaque).toList();
    }

    @Override public void show() {
        try {
            menu.setBorder(glass);
            opaqueItems.forEach(item -> item.setOpaque(false));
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

    private void restore() {
        if (menu.getBorder() == glass) menu.setBorder(original);
        opaqueItems.forEach(item -> item.setOpaque(true));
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
