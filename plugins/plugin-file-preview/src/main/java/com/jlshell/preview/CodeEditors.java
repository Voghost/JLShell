package com.jlshell.preview;

import com.jlshell.plugin.api.ui.FontSpec;
import java.awt.*;
import java.io.File;
import javax.swing.*;
import org.fife.ui.rsyntaxtextarea.*;
import org.fife.ui.rtextarea.RTextScrollPane;

final class CodeEditors {
    private CodeEditors() {}
    static RSyntaxTextArea create(String name, boolean editable) {
        var editor = new RSyntaxTextArea();
        editor.setSyntaxEditingStyle(switch (name) {
            case ".bashrc", ".bash_profile", ".bash_logout", ".zshrc", ".zprofile", ".profile", ".zshenv" ->
                    SyntaxConstants.SYNTAX_STYLE_UNIX_SHELL;
            default -> FileTypeUtil.get().guessContentType(new File(name));
        });
        editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.max(13, UIManager.getFont("Label.font").getSize())));
        editor.setMargin(new Insets(8, 10, 8, 10));
        editor.setCodeFoldingEnabled(true);
        editor.setAntiAliasingEnabled(true);
        editor.setTabSize(4);
        editor.setEditable(editable);
        editor.putClientProperty("jlshell.ideaForm", false);
        return editor;
    }

    static RTextScrollPane scroll(RSyntaxTextArea editor) {
        var scroll = new RTextScrollPane(editor) {
            @Override public void updateUI() {
                super.updateUI();
                setBorder(BorderFactory.createEmptyBorder());
                if (getViewport() != null && getViewport().getView() instanceof RSyntaxTextArea area) {
                    Font font = area.getFont();
                    SwingUtilities.invokeLater(() -> {
                        if (isDisplayable()) {
                            area.setFont(font);
                            theme(area);
                        }
                    });
                }
            }
        };
        scroll.setBorder(BorderFactory.createEmptyBorder());
        theme(editor);
        return scroll;
    }

    static Color color(String key, String fallback) {
        Color color = UIManager.getColor("JLShell." + key);
        return color == null ? UIManager.getColor(fallback) : color;
    }

    static void theme(RSyntaxTextArea editor) {
        Color background = color("formBackground", "TextArea.background");
        boolean dark = background.getRed() + background.getGreen() + background.getBlue() < 384;
        String name = dark ? "dark.xml" : "idea.xml";
        try (var input = RSyntaxTextArea.class.getResourceAsStream("/org/fife/ui/rsyntaxtextarea/themes/" + name)) {
            if (input == null) return;
            Theme palette = Theme.load(input, editor.getFont());
            palette.bgColor = background;
            palette.caretColor = UIManager.getColor("TextArea.foreground");
            palette.selectionBG = color("popupSelection", "TextArea.selectionBackground");
            palette.selectionFG = palette.caretColor;
            palette.useSelectionFG = true;
            palette.currentLineHighlight = color("formRaised", "Panel.background");
            palette.gutterBackgroundColor = background;
            palette.gutterBorderColor = color("border", "controlShadow");
            palette.lineNumberColor = color("secondary", "Label.foreground");
            palette.currentLineNumberColor = color("formLink", "Label.foreground");
            palette.foldIndicatorBG = background;
            palette.foldIndicatorFG = palette.lineNumberColor;
            palette.foldIndicatorArmedFG = palette.currentLineNumberColor;
            if (dark) {
                palette.scheme.getStyle(Token.COMMENT_EOL).foreground = new Color(0x929daa);
                palette.scheme.getStyle(Token.COMMENT_MULTILINE).foreground = new Color(0x929daa);
                palette.scheme.getStyle(Token.LITERAL_STRING_DOUBLE_QUOTE).foreground = new Color(0xaad49a);
                palette.scheme.getStyle(Token.LITERAL_CHAR).foreground = new Color(0xaad49a);
                palette.scheme.getStyle(Token.VARIABLE).foreground = new Color(0xbeb0fa);
                palette.scheme.getStyle(Token.RESERVED_WORD).foreground = new Color(0x85b7ff);
            }
            palette.apply(editor);
            editor.setBackground(background);
            editor.setForeground(palette.caretColor);
            editor.setCurrentLineHighlightColor(palette.currentLineHighlight);
            if (editor.getParent() instanceof JViewport viewport) viewport.setBackground(background);
        } catch (java.io.IOException error) { /* Keep the editor's usable default theme. */ }
    }
    static void font(RSyntaxTextArea editor, FontSpec spec) {
        editor.setFont(new Font(spec.systemDefault() ? Font.MONOSPACED : spec.family(), Font.PLAIN,
                Math.max(8, (int) Math.round(spec.size()))));
    }
}
