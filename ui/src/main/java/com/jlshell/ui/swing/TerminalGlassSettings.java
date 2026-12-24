package com.jlshell.ui.swing;

import com.formdev.flatlaf.util.SystemInfo;
import com.jlshell.plugin.api.lifecycle.Registration;
import com.jlshell.plugin.api.ui.ObservableValue;
import com.jlshell.terminal.model.TerminalColorScheme;
import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.GlassStyle;
import com.jlshell.ui.theme.ThemeService;
import javax.swing.*;
import java.awt.*;
import java.util.function.BiConsumer;

/** A local sample: no desktop pixels or terminal contents are read for the preview. */
public final class TerminalGlassSettings extends JPanel implements AutoCloseable {
    private final Registration subscription;
    private final JCheckBox enabled;
    private final JSlider transparency = new JSlider(1, 100 - ThemeService.MIN_TERMINAL_OPACITY_PERCENT,
            ThemeService.DEFAULT_TERMINAL_TRANSPARENCY);
    private final JSlider chrome = new JSlider(0, GlassStyle.MAX_CHROME);
    private final JSlider menu = new JSlider(0, GlassStyle.MAX_MENU);
    private final JLabel menuPercent = new JLabel();
    private final JButton showMenu;
    private final JToggleButton[] levels = new JToggleButton[3];
    private final JLabel percent = new JLabel(), chromePercent = new JLabel();
    private final Sample sample = new Sample();
    private TerminalColorScheme scheme;
    private boolean syncing;

    public TerminalGlassSettings(ObservableValue<TerminalColorScheme> draft, GlassStyle initial, I18nService i18n,
                                 BiConsumer<Double, GlassStyle> changed) {
        super(new BorderLayout());
        setOpaque(false);
        var body = new JPanel(new BorderLayout(0, 20));
        body.setOpaque(false);
        SettingsStyle.page(body);

        enabled = new JCheckBox(i18n.get("preferences.glass.enable"));
        enabled.setName("terminal.glass.enabled");
        enabled.setEnabled(TerminalBackdrop.supported());
        var reset = new JButton(i18n.get("preferences.glass.reset"));
        reset.setName("terminal.glass.reset");
        reset.setEnabled(enabled.isEnabled());
        var header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(enabled, BorderLayout.WEST);
        header.add(reset, BorderLayout.EAST);
        body.add(header, BorderLayout.NORTH);

        var preview = new JPanel(new BorderLayout(0, 10));
        preview.setOpaque(false);
        var heading = SettingsStyle.section(i18n.get("preferences.glass.preview"));
        showMenu = new JButton(i18n.get("preferences.glass.showMenu"));
        showMenu.setName("terminal.glass.previewMenu");
        heading.add(showMenu, BorderLayout.EAST);
        preview.add(heading, BorderLayout.NORTH);
        preview.add(sample);
        body.add(preview);

        var controls = new JPanel(new BorderLayout(0, 10));
        controls.setOpaque(false);
        controls.add(SettingsStyle.section(i18n.get("preferences.glass.title")), BorderLayout.NORTH);
        var adjust = new JPanel(new GridBagLayout());
        adjust.setOpaque(false);
        chrome.setName("terminal.glass.chrome");
        transparency.setName("terminal.opacity");
        addSlider(adjust, 0, i18n.get("preferences.glass.chrome"), chrome, chromePercent);
        addSlider(adjust, 1, i18n.get("preferences.glass.transparency"), transparency, percent);
        menu.setName("terminal.glass.menu");
        addSlider(adjust, 2, i18n.get("preferences.glass.menu"), menu, menuPercent);
        var group = new ButtonGroup();
        var popup = new JPopupMenu();
        String[] keys = {"soft", "standard", "strong"};
        for (int i = 0; i < levels.length; i++) {
            var button = new JToggleButton(i18n.get("preferences.glass." + keys[i]));
            levels[i] = button;
            button.setName("terminal.glass." + keys[i]);
            button.putClientProperty("FlatLaf.style", "selectedBorderColor: $Component.focusColor;"
                    + " selectedBackground: mix($Component.focusColor,$Panel.background,30%);"
                    + " selectedForeground: $Label.foreground");
            group.add(button);
            var item = new JRadioButtonMenuItem(button.getText());
            item.addActionListener(event -> button.doClick(0));
            button.addItemListener(event -> item.setSelected(button.isSelected()));
            button.addPropertyChangeListener("enabled", event -> item.setEnabled(button.isEnabled()));
            popup.add(item);
        }
        sample.setComponentPopupMenu(popup);
        showMenu.addActionListener(event -> popup.show(sample,
                Math.max(0, sample.getWidth() - popup.getPreferredSize().width - SettingsPreview.INSET), 4));
        var c = new GridBagConstraints();
        c.gridy = 3;
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(6, 0, 6, 18);
        adjust.add(new JLabel(i18n.get("preferences.glass.strength")), c);
        c.gridwidth = 2;
        adjust.add(SettingsStyle.row(levels), c);
        controls.add(adjust);
        String hint = !enabled.isEnabled() ? "unsupported" : WindowsFrameMode.useSolidFrame()
                ? "compatibility" : SystemInfo.isWindows ? "windows" : "hint";
        var detail = new JTextArea(i18n.get("preferences.glass." + hint), 2, 18);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setFocusable(false);
        detail.setEditable(false);
        detail.setOpaque(false);
        detail.setFont(percent.getFont());
        controls.add(detail, BorderLayout.SOUTH);
        body.add(controls, BorderLayout.SOUTH);
        SettingsStyle.controls(body);
        add(SettingsStyle.scroll(body));

        setStyle(initial);
        subscription = draft.subscribe(this::update);
        Runnable publish = () -> {
            if (syncing) return;
            double opacity = previewEnabled() ? (100 - transparency.getValue()) / 100d : 1;
            changed.accept(opacity, previewStyle());
            refreshControls();
            firePropertyChange("glass.preview", null, previewTransparency());
        };
        enabled.addActionListener(event -> publish.run());
        // Terminal-only changes do not require a window material update.
        transparency.addChangeListener(event -> {
            if (!syncing && previewEnabled()) changed.accept((100 - transparency.getValue()) / 100d, previewStyle());
        });
        chrome.addChangeListener(event -> publish.run());
        menu.addChangeListener(event -> publish.run());
        for (var button : levels) button.addActionListener(event -> publish.run());
        reset.addActionListener(event -> {
            syncing = true;
            setStyle(GlassStyle.DEFAULT);
            enabled.setSelected(true);
            transparency.setValue(ThemeService.DEFAULT_TERMINAL_TRANSPARENCY);
            syncing = false;
            publish.run();
        });
    }

    private void setStyle(GlassStyle style) {
        chrome.setValue(style.chromeTransparency());
        menu.setValue(style.menuTransparency());
        levels[style.strength()].setSelected(true);
    }

    GlassStyle previewStyle() {
        int strength = levels[GlassStyle.SOFT].isSelected() ? GlassStyle.SOFT
                : levels[GlassStyle.STRONG].isSelected() ? GlassStyle.STRONG : GlassStyle.STANDARD;
        return new GlassStyle(chrome.getValue(), menu.getValue(), strength);
    }

    boolean previewEnabled() { return enabled.isSelected(); }
    int previewTransparency() { return previewEnabled() ? chrome.getValue() : 0; }

    @Override public void close() { subscription.close(); }

    private static void addSlider(JPanel panel, int row, String text, JSlider slider, JLabel percent) {
        var c = new GridBagConstraints();
        c.gridy = row;
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(7, 0, 7, 18);
        var label = new JLabel(text);
        label.setLabelFor(slider);
        slider.setOpaque(false);
        panel.add(label, c);
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(slider, c);
        c.weightx = 0;
        c.insets.right = 0;
        percent.setHorizontalAlignment(SwingConstants.RIGHT);
        percent.setPreferredSize(new Dimension(percent.getFontMetrics(percent.getFont()).stringWidth("100%"), label.getPreferredSize().height));
        panel.add(percent, c);
    }

    private void update(TerminalColorScheme scheme) {
        syncing = true;
        this.scheme = scheme;
        enabled.setSelected(enabled.isEnabled() && scheme.opacity() < 1);
        if (enabled.isSelected()) transparency.setValue((int) Math.round((1 - scheme.opacity()) * 100));
        refreshControls();
        syncing = false;
    }

    private void refreshControls() {
        showMenu.setEnabled(previewEnabled());
        for (var button : levels) button.setEnabled(previewEnabled());
        updateSlider(menu, menuPercent);
        updateSlider(transparency, percent);
        updateSlider(chrome, chromePercent);
        sample.repaint();
    }

    private void updateSlider(JSlider slider, JLabel label) {
        slider.setEnabled(enabled.isEnabled() && enabled.isSelected());
        label.setText(enabled.isSelected() ? slider.getValue() + "%" : "0%");
        label.setEnabled(slider.isEnabled());
    }

    private final class Sample extends SettingsPreview {
        Sample() {
            setName("terminal.glass.preview");
            setPreferredSize(new Dimension(320, 178));
        }

        @Override public void updateUI() {
            super.updateUI();
            // A component popup is detached when the settings window changes theme.
            if (getComponentPopupMenu() != null) SwingUtilities.updateComponentTreeUI(getComponentPopupMenu());
        }

        @Override void paintSample(Graphics2D g, int w, int h) {
            if (scheme == null || w < 130 || h < 90) return;
            // The OS owns the real backdrop. Simulate its diffusion over the local swatch.
            int strength = previewStyle().strength();
            int alpha = 52 + 58 * strength;
            g.setColor(scheme.isLight() ? new Color(255, 255, 255, alpha + 26) : new Color(37, 40, 44, alpha));
            g.fillRect(0, 0, w, h);
            int x = Math.min(148, w / 4), top = 30;
            int outer = previewTransparency();
            g.setPaint(new GradientPaint(0, 0, WorkbenchGlass.surface(SwingTheme.color("headerTint"), outer, .85),
                    w / 2f, 0, WorkbenchGlass.surface(SwingTheme.color("frame"), outer)));
            g.fillRect(0, 0, w, top);
            g.setColor(WorkbenchGlass.surface(SwingTheme.color("panel"), outer, .82));
            g.fillRect(0, top, x, h - top);
            g.setColor(previewEnabled() ? scheme.glassTint() : scheme.background());
            g.fillRect(x, top, w - x, h - top);
            g.setFont(enabled.getFont().deriveFont(Font.BOLD, 12f));
            g.setColor(enabled.getForeground());
            g.drawString("JLShell", (w - g.getFontMetrics().stringWidth("JLShell")) / 2, 20);
            Color subtle = SwingTheme.color("secondary");
            dots(g, subtle, 15);
            for (int i = 0; i < 3; i++) {
                int row = top + 20 + i * 22;
                g.setColor(subtle);
                g.drawRoundRect(13, row, 9, 7, 3, 3);
                g.setColor(new Color(subtle.getRed(), subtle.getGreen(), subtle.getBlue(), 100));
                g.fillRoundRect(30, row + 2, (x - 42) * (4 - i % 2) / 5, 4, 4, 4);
            }
            int left = x + 20, y = top + 30;
            g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            Color prompt = scheme.isLight() ? new Color(0x07566A) : new Color(0x8DE6DA);
            g.setColor(prompt);
            g.drawString("~/src", left, y);
            g.setColor(scheme.foreground());
            g.drawString("$ ls", left + g.getFontMetrics().stringWidth("~/src  "), y);
            g.drawString(w >= 240 ? "docs  src  README.md" : "docs  src", left, y + 19);
            g.setColor(prompt);
            g.drawString("$", left, y + 38);
            g.setColor(scheme.cursorColor());
            g.fillRect(left + 15, y + 27, 7, 13);
        }
    }
}
