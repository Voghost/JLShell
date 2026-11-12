package com.jlshell.preview;

import com.jlshell.plugin.api.ui.FontSpec;
import java.awt.*;
import java.io.File;
import javax.swing.*;
import org.fife.ui.rsyntaxtextarea.*;

final class CodeEditors {
    private CodeEditors() {}
    static RSyntaxTextArea create(String name, boolean editable) {
        var editor = new RSyntaxTextArea(24, 80);
        editor.setSyntaxEditingStyle(FileTypeUtil.get().guessContentType(new File(name)));
        editor.setCodeFoldingEnabled(true);
        editor.setAntiAliasingEnabled(true);
        editor.setTabSize(4);
        editor.setEditable(editable);
        theme(editor);
        return editor;
    }
    static void theme(RSyntaxTextArea editor) {
        Color background = UIManager.getColor("Panel.background");
        boolean dark = background != null && background.getRed() + background.getGreen() + background.getBlue() < 384;
        String name = dark ? "dark.xml" : "default.xml";
        try (var input = RSyntaxTextArea.class.getResourceAsStream("/org/fife/ui/rsyntaxtextarea/themes/" + name)) {
            if (input != null) Theme.load(input).apply(editor);
        } catch (java.io.IOException error) { /* Keep the editor's usable default theme. */ }
    }
    static void font(RSyntaxTextArea editor, FontSpec spec) {
        editor.setFont(new Font(spec.systemDefault() ? Font.MONOSPACED : spec.family(), Font.PLAIN,
                Math.max(8, (int) Math.round(spec.size()))));
    }
}
