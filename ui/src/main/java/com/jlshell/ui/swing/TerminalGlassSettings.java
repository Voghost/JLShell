package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.ui.service.I18nService;
import javax.swing.*;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.util.function.DoubleConsumer;

/** A local sample: no desktop pixels or terminal contents are read for the preview. */
final class TerminalGlassSettings extends JPanel {
    private final JCheckBox enabled;
    private final JSlider transparency = new JSlider(1, 50, 28);
    private final JLabel percent = new JLabel();
    private final Sample sample = new Sample();
    private final DoubleConsumer changed;
    private boolean syncing;

    TerminalGlassSettings(TerminalColorScheme initial, I18nService i18n, DoubleConsumer changed) {
        super(new GridLayout(1, 2, 24, 0));
        this.changed = changed;
        setOpaque(false);
        setName("terminal.glass");
        enabled = new JCheckBox(i18n.get("preferences.terminal.glass.enable"));
        enabled.setName("terminal.glass.enabled");
        enabled.setEnabled(TerminalBackdrop.supported());
        transparency.setName("terminal.opacity");
        var controls = new JPanel(new BorderLayout(0, 8));
        controls.setOpaque(false);
        controls.add(enabled, BorderLayout.NORTH);
        var adjust = new JPanel(new BorderLayout(12, 0));
        adjust.setOpaque(false);
        var label = new JLabel(i18n.get("preferences.terminal.glass.transparency"));
        label.setLabelFor(transparency);
        adjust.add(label, BorderLayout.WEST);
        adjust.add(transparency);
        percent.setHorizontalAlignment(SwingConstants.RIGHT);
        percent.setPreferredSize(new Dimension(percent.getFontMetrics(percent.getFont()).stringWidth("100%"), 20));
        adjust.add(percent, BorderLayout.EAST);
        controls.add(adjust);
        String hint = !TerminalBackdrop.supported() ? "unsupported" : SystemInfo.isWindows ? "windows" : "hint";
        var detail = new JTextArea(i18n.get("preferences.terminal.glass." + hint), 2, 18);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setFocusable(false);
        detail.setEditable(false);
        detail.setOpaque(false);
        detail.setFont(label.getFont());
        controls.add(SettingsStyle.secondary(detail), BorderLayout.SOUTH);
        add(controls);
        add(sample);
        enabled.addActionListener(event -> publish());
        transparency.addChangeListener(event -> publish());
        update(initial);
    }

    void update(TerminalColorScheme scheme) {
        syncing = true;
        enabled.setSelected(scheme.opacity() < 1);
        if (enabled.isSelected()) transparency.setValue((int) Math.round((1 - scheme.opacity()) * 100));
        transparency.setEnabled(enabled.isEnabled() && enabled.isSelected());
        percent.setText(enabled.isSelected() ? transparency.getValue() + "%" : "0%");
        percent.setEnabled(transparency.isEnabled());
        sample.scheme = scheme;
        sample.repaint();
        syncing = false;
    }

    private void publish() {
        if (!syncing) changed.accept(enabled.isSelected() ? (100 - transparency.getValue()) / 100d : 1);
    }

    private static final class Sample extends JComponent {
        private TerminalColorScheme scheme;
        Sample() { setPreferredSize(new Dimension(270, 120)); }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                int w = getWidth(), h = getHeight();
                if (w < 32 || h < 32) return;
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.clip(new RoundRectangle2D.Float(0, 0, w, h, 22, 22));
                g.setPaint(new LinearGradientPaint(0, h, w, 0, new float[]{0, .4f, .7f, 1},
                        new Color[]{new Color(0x39AEBC), new Color(0x224592), new Color(0x886AE3), new Color(0xE092AE)}));
                g.fillRect(0, 0, w, h);
                var pane = new RoundRectangle2D.Float(12, 12, w - 24, h - 24, 16, 16);
                g.setComposite(AlphaComposite.SrcOver.derive((float) (.5 + .5 * Math.max(.5, scheme.opacity()))));
                g.setColor(scheme.background());
                g.fill(pane);
                g.setComposite(AlphaComposite.SrcOver);
                g.setColor(new Color(255, 255, 255, 60));
                g.draw(pane);
                g.clip(pane);
                int y = h / 2 - 15;
                g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
                g.setColor(scheme.isLight() ? new Color(0x07566A) : new Color(0x8DE6DA));
                g.drawString("~/workspace", 28, y);
                g.setColor(scheme.foreground());
                g.drawString("$ ls", 28 + g.getFontMetrics().stringWidth("~/workspace  "), y);
                g.drawString("docs   src   README.md", 28, y + 21);
                g.setColor(scheme.isLight() ? new Color(0x154A80) : new Color(0x8DE6DA));
                g.drawString("$", 28, y + 42);
                g.setColor(scheme.cursorColor());
                g.fillRect(45, y + 30, 7, 14);
            } finally { g.dispose(); }
        }
    }
}
