package com.jlshell.ui.swing.idea;

import com.formdev.flatlaf.util.SystemInfo;
import javax.swing.*;
import java.awt.*;

/** Shared host and plugin popup styling, retaining the platform's menu popup lifecycle. */
public final class IdeaTooltipPopupFactory extends PopupFactory {
    private final PopupFactory delegate;
    public IdeaTooltipPopupFactory(PopupFactory delegate) { this.delegate = delegate instanceof IdeaTooltipPopupFactory previous ? previous.delegate : delegate; }

    @Override public Popup getPopup(Component owner, Component contents, int x, int y) {
        if (contents instanceof JPopupMenu menu && !(menu instanceof javax.swing.plaf.basic.ComboPopup)) {
            return IdeaMenuPopup.create(delegate, owner, menu, x, y);
        }
        if (!(contents instanceof JToolTip tip)) return delegate.getPopup(owner, contents, x, y);
        GraphicsConfiguration configuration = owner == null ? null : owner.getGraphicsConfiguration();
        if (configuration == null || !SystemInfo.isWindows
                && !configuration.getDevice().isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT))
            return delegate.getPopup(owner, contents, x, y);
        Window parent = SwingUtilities.getWindowAncestor(owner);
        JWindow window = new JWindow(parent, configuration);
        window.setName("idea.tooltipWindow"); window.setType(Window.Type.POPUP);
        window.setFocusableWindowState(false);
        boolean alpha = IdeaPopupWindow.configure(window, true);
        tip.putClientProperty("JLShell.tooltipSurface", true);
        window.setContentPane(new IdeaPopupSurface(tip, alpha, true));
        window.pack();
        IdeaPopupWindow.decorate(window, true);
        Rectangle screen = new Rectangle(configuration.getBounds());
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration);
        screen.x += insets.left; screen.y += insets.top;
        screen.width -= insets.left + insets.right; screen.height -= insets.top + insets.bottom;
        int margin = (alpha ? IdeaPopupSurface.SHADOW : 0) + 1;
        window.setLocation(Math.max(screen.x, Math.min(x - margin, screen.x + screen.width - window.getWidth())),
                Math.max(screen.y, Math.min(y - margin, screen.y + screen.height - window.getHeight())));
        return new Popup() {
            @Override public void show() { window.setVisible(true); }
            @Override public void hide() {
                window.dispose();
                tip.putClientProperty("JLShell.tooltipSurface", null);
                window.getContentPane().removeAll();
            }
        };
    }
}
