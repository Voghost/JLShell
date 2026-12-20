package com.jlshell.preview;

import com.jlshell.plugin.api.host.HostExtensions.FileRef;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import javax.swing.*;

final class PreviewBar {
    private PreviewBar() {}

    static JLabel muted(String text) {
        var label = new JLabel(text) {
            @Override public Color getForeground() { return CodeEditors.color("secondary", "Label.foreground"); }
        };
        label.putClientProperty("html.disable", true);
        label.putClientProperty("JLShell.secondaryForeground", true);
        return label;
    }

    static JPanel strip(boolean top) {
        var bar = new JPanel(new BorderLayout(10, 0)) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                var fill = (Graphics2D) g.create();
                fill.setColor(CodeEditors.color(top ? "formRaised" : "formBackground", "Panel.background"));
                fill.setComposite(AlphaComposite.SrcOver.derive(top ? .35f : .18f));
                fill.fillRect(0, 0, getWidth(), getHeight());
                fill.dispose();
                g.setColor(CodeEditors.color("border", "controlShadow"));
                g.fillRect(0, top ? getHeight()-1 : 0, getWidth(), 1);
            }
        };
        bar.setOpaque(false);
        int pad = top ? 8 : 4;
        bar.setBorder(BorderFactory.createEmptyBorder(pad, 12, pad, 12));
        return bar;
    }

    static JPanel header(FileRef file, JComponent actions) {
        var bar = strip(true);
        var location = new JPanel(new BorderLayout(8, 0));
        location.setOpaque(false);
        var source = new JLabel(file.remote() ? "SFTP" : "本地") {
            @Override protected void paintComponent(Graphics g) {
                var copy = (Graphics2D) g.create();
                copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                copy.setColor(getForeground());
                copy.setComposite(AlphaComposite.SrcOver.derive(.12f));
                copy.fillRoundRect(0, (getHeight()-getPreferredSize().height)/2, getWidth(), getPreferredSize().height, 10, 10);
                copy.dispose();
                super.paintComponent(g);
            }
            @Override public Color getForeground() { return CodeEditors.color("formLink", "Label.foreground"); }
        };
        source.setBorder(BorderFactory.createEmptyBorder(3, 7, 3, 7));
        location.add(source, BorderLayout.WEST);
        var path = new JLabel(file.path()) {
            @Override public void setBounds(int x, int y, int width, int height) {
                super.setBounds(x, y, width, height);
                String full = file.path();
                var metrics = getFontMetrics(getFont());
                if (metrics.stringWidth(full) > width) {
                    int start = Math.max(0,full.length()-file.name().length());
                    for (int i = start-2; i >= 0; i--) {
                        if (full.charAt(i) != '/' && full.charAt(i) != '\\') continue;
                        if (metrics.stringWidth("…" + full.substring(i)) > width) break;
                        start = i;
                    }
                    full = start == full.length()-file.name().length() ? file.name() : "…" + full.substring(start);
                }
                if (!getText().equals(full)) setText(full);
            }
        };
        path.putClientProperty("html.disable", true);
        path.setToolTipText(file.path());
        location.add(path);
        var copy = tool(Glyph.COPY, "复制完整路径");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(file.path()), null));
        location.add(copy, BorderLayout.EAST);
        bar.add(location);
        bar.add(actions, BorderLayout.EAST);
        return bar;
    }

    static JButton tool(Glyph icon, String tip) {
        var button = new JButton(icon) {
            @Override protected void paintComponent(Graphics g) {
                boolean active = isSelected() || isFocusOwner();
                if (isEnabled() && (active || getModel().isRollover() || getModel().isPressed())) {
                    var fill = (Graphics2D) g.create();
                    fill.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    Color accent = CodeEditors.color("formLink", "Label.foreground");
                    fill.setColor(active ? accent : getForeground());
                    fill.setComposite(AlphaComposite.SrcOver.derive(getModel().isPressed() ? .22f : active ? .15f : .09f));
                    int arc = Math.max(10, UIManager.getInt("Component.arc"));
                    fill.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, arc, arc);
                    if (isFocusOwner()) {
                        fill.setComposite(AlphaComposite.SrcOver.derive(.85f));
                        fill.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, arc, arc);
                    }
                    fill.dispose();
                }
                super.paintComponent(g);
            }
        };
        button.putClientProperty("jlshell.ideaForm", false);
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setBorder(BorderFactory.createEmptyBorder());
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setMinimumSize(new Dimension(28,28));
        button.setMaximumSize(new Dimension(30,30));
        button.setPreferredSize(new Dimension(30,30));
        button.setToolTipText(tip);
        button.getAccessibleContext().setAccessibleName(tip);
        return button;
    }

    enum Glyph implements Icon {
        COPY, SEARCH, WRAP, RELOAD, UP, DOWN, CLOSE, PLUS, MINUS, FIT;
        public int getIconWidth() { return 16; }
        public int getIconHeight() { return 16; }
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            var g = (Graphics2D)graphics.create();
            g.translate(x,y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(1.45f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(c != null && !c.isEnabled() ? UIManager.getColor("Label.disabledForeground")
                    : CodeEditors.color("icon", "Label.foreground"));
            switch (this) {
                case COPY -> { g.drawRoundRect(5,5,9,9,3,3); g.drawPolyline(new int[]{2,2,10},new int[]{10,2,2},3); }
                case SEARCH -> { g.drawOval(2,2,9,9); g.drawLine(10,10,14,14); }
                case WRAP -> {
                    g.drawLine(2,3,13,3); g.drawLine(2,8,11,8); g.drawArc(9,8,5,5,90,-180);
                    g.drawLine(11,13,7,13); g.drawPolyline(new int[]{9,7,9}, new int[]{11,13,15},3);
                }
                case RELOAD -> { g.drawArc(2,2,12,12,45,292); g.drawPolyline(new int[]{9,13,13},new int[]{4,4,0},3); }
                case UP, DOWN -> { int d = this == UP ? 2 : -2; g.drawPolyline(new int[]{3,8,13},new int[]{8+d,8-d,8+d},3); }
                case CLOSE -> { g.drawLine(4,4,12,12); g.drawLine(4,12,12,4); }
                case PLUS, MINUS -> { g.drawLine(3,8,13,8); if (this==PLUS) g.drawLine(8,3,8,13); }
                case FIT -> { for (int i=0;i<4;i++) { g.drawLine(2,2,6,2); g.drawLine(2,2,2,6); g.rotate(Math.PI/2,8,8); } }
            }
            g.dispose();
        }
    }
}
