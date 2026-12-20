package com.jlshell.ui.swing;

import com.jlshell.ui.service.I18nService;
import com.jlshell.ui.theme.ThemeService;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import javax.swing.*;

/** 统一提示和确认。仅合并仍在显示的相同提示，每次确认都必须单独作答。 */
public final class SwingMessages {
    public enum Type { INFO, ERROR }
    private record Notice(String title, String name, String message, Type type) {}
    private static final Map<Notice, CompletableFuture<Void>> VISIBLE = new HashMap<>(); // EDT only
    private static final int DIALOG_WIDTH = 560;
    private SwingMessages() {}

    public static CompletableFuture<Void> show(String title, String message, ThemeService themes, I18nService i18n) {
        return notice(title, "jlshell.message", message, Type.INFO, themes, i18n);
    }

    public static CompletableFuture<Void> error(String title, String message, ThemeService themes, I18nService i18n) {
        return notice(title, "jlshell.message", message, Type.ERROR, themes, i18n);
    }

    /** Dialog children retain their parent’s active theme, including an unsaved settings preview. */
    public static CompletableFuture<Void> notice(String title, String name, String message, Type type, I18nService i18n) {
        return notice(title, name, message, type, null, i18n);
    }

    private static CompletableFuture<Void> notice(String title, String name, String message, Type type,
                                                   ThemeService themes, I18nService i18n) {
        if (!SwingUtilities.isEventDispatchThread()) {
            return CompletableFuture.completedFuture(null).thenComposeAsync(
                    unused -> notice(title, name, message, type, themes, i18n), SwingUtilities::invokeLater);
        }
        Notice key = new Notice(title, name, Objects.requireNonNullElse(message, title), type);
        var open = VISIBLE.get(key);
        if (open != null) return open.copy();
        var shown = SwingFormDialog.showMessageAsync(title, name, i18n, () -> {
            if (themes != null) SwingTheme.install(themes);
            return new MessageBody(key.message(), type == Type.ERROR ? "error" : "information", i18n);
        }, DIALOG_WIDTH, 0);
        VISIBLE.put(key, shown);
        shown.whenComplete((unused, failure) -> VISIBLE.remove(key, shown));
        // One caller cancelling its continuation must not dismiss or orphan another caller’s notice.
        return shown.copy();
    }

    public static CompletableFuture<Boolean> confirm(String title, String message, ThemeService themes, I18nService i18n) {
        return confirm(title, message, null, themes, i18n);
    }

    public static CompletableFuture<Boolean> confirm(String title, String message, String action,
                                                     ThemeService themes, I18nService i18n) {
        return confirmNamed(title, "jlshell.confirm", message, action, themes, i18n);
    }

    public static CompletableFuture<Boolean> confirmNamed(String title, String name, String message,
                                                          String action, I18nService i18n) {
        return confirmNamed(title, name, message, action, null, i18n);
    }

    private static CompletableFuture<Boolean> confirmNamed(String title, String name, String message, String action,
                                                           ThemeService themes, I18nService i18n) {
        return SwingFormDialog.open(title, name, i18n, () -> {
            if (themes != null) SwingTheme.install(themes);
            return new SwingFormDialog.Form<>(new MessageBody(message, "question", i18n), () -> true, action);
        }, DIALOG_WIDTH, 0, SwingFormDialog.Purpose.CONFIRMATION).thenApply(Boolean.TRUE::equals);
    }

    public static CompletableFuture<String> choose(String title, String message, List<String> choices,
                                                    ThemeService themes, I18nService i18n) {
        return SwingFormDialog.open(title, "jlshell.choice", i18n, () -> {
            SwingTheme.install(themes);
            return new SwingFormDialog.Form<>(new MessageBody(message, "question", i18n), () -> null, null,
                    choices.stream().map(text -> new SwingFormDialog.Choice<>(text, text)).toList());
        }, DIALOG_WIDTH, 0, SwingFormDialog.Purpose.CONFIRMATION);
    }

    private static final class MessageBody extends JPanel implements SwingFormDialog.MessageActions {
        private final JTextArea text;
        private final I18nService i18n;

        MessageBody(String message, String icon, I18nService i18n) {
            super(new BorderLayout(16, 0));
            this.i18n = i18n;
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));
            JLabel badge = new JLabel(UIManager.getIcon("OptionPane." + icon + "Icon"));
            badge.setName("dialog.icon." + icon);
            badge.setVerticalAlignment(SwingConstants.TOP);
            add(badge, BorderLayout.WEST);
            text = new JTextArea(message);
            text.setName("dialog.message");
            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setOpaque(false);
            text.setFont(UIManager.getFont("Label.font"));
            text.setBorder(BorderFactory.createEmptyBorder());
            text.setCaretPosition(0);
            JScrollPane scroll = new JScrollPane(text);
            scroll.setName("dialog.messageScroll");
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.setOpaque(false);
            scroll.getViewport().setOpaque(false);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

            // Measure the chosen font with CJK wrapping. Very long diagnostics always scroll.
            int width = DIALOG_WIDTH - 48 - 16 - badge.getPreferredSize().width - 16;
            text.setSize(width, Short.MAX_VALUE);
            int height = text.getDocument().getLength() > 1800 ? 320 : text.getPreferredSize().height;
            int top = Math.max(0, (badge.getPreferredSize().height - height) / 2);
            text.setBorder(BorderFactory.createEmptyBorder(top, 0, 0, 0));
            scroll.setPreferredSize(new Dimension(width, Math.min(320, height + top)));
            add(scroll, BorderLayout.CENTER);
        }

        @Override public void addActions(JPanel footer) {
            JButton copy = new JButton(i18n.get("dialog.copyDetails"));
            copy.setName("dialog.copy");
            copy.addActionListener(event -> {
                try {
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text.getText()), null);
                    copy.setText(i18n.get("dialog.copied"));
                } catch (IllegalStateException | SecurityException unavailable) {
                    text.requestFocusInWindow();
                    text.selectAll();
                    copy.setText(i18n.get("dialog.copyManually"));
                }
            });
            footer.add(copy);
        }
    }
}
