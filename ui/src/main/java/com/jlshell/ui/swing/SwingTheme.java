package com.jlshell.ui.swing;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jlshell.ui.theme.AppTheme;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.Map;

/** 统一 Swing 控件、HiDPI 和 IDEA New UI 的主题配置。仅在 EDT 使用。 */
public final class SwingTheme {
    private static boolean registered;
    private static AppTheme installedTheme;
    private static String installedAccent, installedFamily;
    private static int installedSize;
    private static long revision;

    static long revision() { return revision; }

    public static boolean isCurrent(AppTheme theme, String accent, String family, int size) {
        return registered && theme == installedTheme && java.util.Objects.equals(accent, installedAccent)
                && java.util.Objects.toString(family, "").equals(installedFamily) && size == installedSize;
    }

    private SwingTheme() {}

    public static void install(com.jlshell.ui.theme.ThemeService themes) {
        install(themes.currentTheme(), themes.accentColor().color(), themes.uiFontFamily(), themes.uiFontSize());
    }

    public static void install(AppTheme theme, String accent, String family, int size) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Swing theme requires EDT");
        if (isCurrent(theme, accent, family, size)) return;
        Font previous = UIManager.getFont("defaultFont");
        if (!registered) {
            FlatLaf.registerCustomDefaultsSource("com.jlshell.ui.swing.theme");
            WindowsWindowCorners.followOwnedDialogs();
            registered = true;
        }
        // Windows/Linux 使用同一套主题化标题栏；macOS 保留系统窗口按钮。
        if (com.formdev.flatlaf.util.SystemInfo.isMacOS) System.setProperty("apple.laf.useScreenMenuBar", "true");
        FlatLaf.setUseNativeWindowDecorations(!WindowsFrameMode.useSolidFrame());
        // Resolve the accent before FlatLaf derives component defaults, including inactive selections.
        FlatLaf laf = theme == AppTheme.DARK ? new FlatDarkLaf() : new FlatLightLaf();
        laf.setExtraDefaults(Map.of("@accentColor", accent));
        if (!FlatLaf.setup(laf)) {
            throw new IllegalStateException("Unable to install Swing look and feel");
        }
        if (com.formdev.flatlaf.util.SystemInfo.isWindows
                && java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints") instanceof Map<?, ?> hints) {
            // Let Windows choose ClearType orientation and contrast, including on a cold opaque start.
            var defaults = UIManager.getLookAndFeelDefaults();
            for (var key : java.util.List.of(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                    java.awt.RenderingHints.KEY_TEXT_LCD_CONTRAST)) {
                Object value = hints.get(key);
                if (value != null && key.isCompatibleValue(value)) defaults.put(key, value);
            }
        }
        javax.swing.PopupFactory.setSharedInstance(new com.jlshell.ui.swing.idea.IdeaTooltipPopupFactory(
                javax.swing.PopupFactory.getSharedInstance()));
        // Match IDEA's 1.2s initial tooltip delay and 4s dismiss window.
        javax.swing.ToolTipManager toolTips = javax.swing.ToolTipManager.sharedInstance();
        toolTips.setInitialDelay(1200);
        toolTips.setDismissDelay(4000);
        toolTips.setReshowDelay(500);
        Font uiFont = resolveFont(family, size);
        // FlatLaf 的 ActiveFont 随 defaultFont 派生。不要把上一个主题的全部字体固化在开发者默认值里。
        UIManager.put("defaultFont", new javax.swing.plaf.FontUIResource(uiFont));
        UIManager.put("JLShell.previousFont", previous == null ? uiFont : previous);
        installedTheme = theme; installedAccent = accent;
        installedFamily = java.util.Objects.toString(family, ""); installedSize = size;
        revision++;
    }

    static Font resolveFont(String family, int size) {
        if (family != null && !family.isBlank() && !"System".equalsIgnoreCase(family)) {
            return com.formdev.flatlaf.util.FontUtils.getCompositeFont(family, Font.PLAIN, size);
        }
        // Read the unmodified system composite font, even when switching back from a custom family.
        Font base = UIManager.getLookAndFeelDefaults().getFont("defaultFont");
        if (base == null) base = UIManager.getFont("Label.font");
        return base.deriveFont(Font.PLAIN, (float) size);
    }

    public static Color color(String key) {
        return UIManager.getColor("JLShell." + key);
    }

    static Color iconColor(Component component) {
        return component != null && !component.isEnabled() ? UIManager.getColor("Label.disabledForeground")
                : color("icon");
    }

    /** Paint from the current palette instead of freezing the color when a dialog is built. */
    static javax.swing.border.Border border(int top, int left, int bottom, int right) {
        return new javax.swing.border.AbstractBorder() {
            public java.awt.Insets getBorderInsets(Component component) { return new java.awt.Insets(top, left, bottom, right); }
            public java.awt.Insets getBorderInsets(Component component, java.awt.Insets insets) {
                insets.set(top, left, bottom, right); return insets;
            }
            public void paintBorder(Component component, java.awt.Graphics graphics, int x, int y, int width, int height) {
                java.awt.Graphics g = graphics.create();
                try {
                    g.setColor(color("border"));
                    if (top > 0) g.fillRect(x, y, width, top);
                    if (left > 0) g.fillRect(x, y, left, height);
                    if (bottom > 0) g.fillRect(x, y + height - bottom, width, bottom);
                    if (right > 0) g.fillRect(x + width - right, y, right, height);
                } finally { g.dispose(); }
            }
        };
    }

    public static void update(Component component) {
        update(component, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    // A monitor change updates FontMetrics but nested layout managers can still
    // have the old preferred widths. Discard layout caches without reinstalling UIs.
    static void invalidateMetrics(Component component) {
        if (component instanceof JediTermWidget) return;
        if (component instanceof Container parent) {
            for (Component child : parent.getComponents()) invalidateMetrics(child);
        }
        component.invalidate();
    }

    static void update(Component component, Set<Component> updated) {
        // 保留 JediTerm 的自绘终端面板和滚动条 UI；终端配色由会话的配色监听器更新。
        if (component instanceof JediTermWidget || !updated.add(component)) return;
        if (component instanceof JComponent jc) {
            Font original = jc.getFont(), previous = UIManager.getFont("JLShell.previousFont");
            if (jc.getClientProperty("jlshell.fontScale") == null && original != null
                    && !(original instanceof javax.swing.plaf.UIResource)) {
                jc.putClientProperty("jlshell.fontScale", original.getSize2D() / Math.max(1, previous.getSize2D()));
                jc.putClientProperty("jlshell.fontStyle", original.getStyle());
            }
            var previousUI = jc.getUI();
            jc.updateUI();
            if (jc instanceof javax.swing.JLabel label && previousUI instanceof WindowsLabelUI windowsUI)
                windowsUI.reinstall(label);
            if (Boolean.TRUE.equals(jc.getClientProperty("jlshell.ideaForm"))) IdeaFormStyle.apply(jc);
            if (Boolean.TRUE.equals(jc.getClientProperty("JLShell.primaryAction"))) {
                jc.setBackground(UIManager.getColor("Component.focusColor")); jc.setForeground(Color.WHITE);
            }
            if (Boolean.TRUE.equals(jc.getClientProperty("JLShell.secondaryForeground"))) {
                jc.setForeground(color("secondary"));
            }
            if (jc.getClientProperty("jlshell.fontScale") instanceof Float scale) {
                Font base = UIManager.getFont("defaultFont");
                jc.setFont(base.deriveFont((Integer) jc.getClientProperty("jlshell.fontStyle"), base.getSize2D() * scale));
            }
        }
        // TreeCellRenderer 不在组件子树中，其缓存颜色也必须随主题更新。
        if (component instanceof javax.swing.JTree tree && tree.getCellRenderer() instanceof Component renderer) {
            update(renderer, updated);
        }
        if (component instanceof javax.swing.JMenu menu) update(menu.getPopupMenu(), updated);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) update(child, updated);
        }
    }
}
