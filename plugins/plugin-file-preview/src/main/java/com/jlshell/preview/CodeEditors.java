package com.jlshell.preview;

import com.jlshell.plugin.api.ui.FontSpec;
import java.awt.*;
import java.io.File;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.swing.*;
import org.fife.ui.rsyntaxtextarea.*;
import org.fife.ui.rtextarea.RTextScrollPane;
import static org.fife.ui.rsyntaxtextarea.SyntaxConstants.*;

final class CodeEditors {
    private static final Pattern LOG_NAME = Pattern.compile(
            "(?:(?:.*[._-])?(?:log|syslog|messages|dmesg)|.*\\.(?:out|err|trace)|secure|kern|auth|boot|syslog-ng)"
            + "(?:[._-]\\d[\\d._-]*)?(?:\\.txt)?");

    private CodeEditors() {}

    static boolean isLog(String name) {
        return LOG_NAME.matcher(new File(name).getName().toLowerCase(Locale.ROOT)).matches();
    }

    static boolean isText(String name) {
        String file = new File(name).getName().toLowerCase(Locale.ROOT);
        return !SYNTAX_STYLE_NONE.equals(syntax(file)) || switch (file.substring(file.lastIndexOf('.') + 1)) {
            case "txt", "text", "rst", "adoc", "tsv", "diff", "patch", "readme", "license", "licence",
                 "changelog", "authors", "contributors", "notice", "todo", "version" -> true;
            default -> false;
        };
    }

    static String syntax(String name) {
        String file = new File(name).getName().toLowerCase(Locale.ROOT);
        if (LOG_NAME.matcher(file).matches()) return PreviewTokens.LOG;
        if (file.startsWith(".env.")) return SYNTAX_STYLE_ENV;
        if (file.startsWith("dockerfile.") || file.startsWith("containerfile.")) return SYNTAX_STYLE_DOCKERFILE;
        return switch (file) {
            case ".bashrc", ".bash_profile", ".bash_logout", ".zshrc", ".zprofile", ".profile",
                 ".zlogin", ".zshenv", ".bash_aliases", ".bash_history", ".zsh_history" -> SYNTAX_STYLE_UNIX_SHELL;
            case "dockerfile", "containerfile" -> SYNTAX_STYLE_DOCKERFILE;
            case "gnumakefile" -> SYNTAX_STYLE_MAKEFILE;
            case "go.mod", "go.sum", "go.work" -> SYNTAX_STYLE_GO;
            case "cmakelists.txt" -> PreviewTokens.CONFIG;
            case "jenkinsfile" -> SYNTAX_STYLE_GROOVY;
            case "vagrantfile", "gemfile", "rakefile" -> SYNTAX_STYLE_RUBY;
            case "config", "ssh_config", "sshd_config", "crontab", "fstab", "sudoers", "sysctl.conf",
                 ".gitconfig", ".gitignore", ".dockerignore", ".npmrc", ".gitmodules", ".tmux.conf",
                 ".gitattributes", ".curlrc", ".wgetrc", ".inputrc" -> PreviewTokens.CONFIG;
            case ".viminfo", ".vimrc", ".gvimrc", "_vimrc" -> PreviewTokens.VIM;
            default -> switch (file.substring(file.lastIndexOf('.') + 1)) {
                case "bash", "fish", "zsh", "ksh", "csh", "command" -> SYNTAX_STYLE_UNIX_SHELL;
                case "env" -> SYNTAX_STYLE_ENV;
                case "vim" -> PreviewTokens.VIM;
                case "conf", "cnf", "cfg", "config", "toml", "service", "socket", "timer", "target", "nginx",
                     "mount", "desktop", "rules", "repo", "cmake" -> PreviewTokens.CONFIG;
                case "jsonc", "json5", "eslintrc", "prettierrc" -> SYNTAX_STYLE_JSON_WITH_COMMENTS;
                case "jsonl", "ndjson", "ipynb", "geojson" -> SYNTAX_STYLE_JSON;
                case "jsx", "mjs", "cjs" -> SYNTAX_STYLE_JAVASCRIPT;
                case "cts", "mts" -> SYNTAX_STYLE_TYPESCRIPT;
                case "vue", "svelte", "astro", "xhtml", "ejs", "erb" -> SYNTAX_STYLE_HTML;
                case "jspx" -> SYNTAX_STYLE_JSP;
                case "scss", "sass", "styl" -> SYNTAX_STYLE_CSS;
                case "plist", "xaml", "fxml", "csproj", "rss", "atom" -> SYNTAX_STYLE_XML;
                case "markdown", "mdx", "mdown", "mkd", "rmd" -> SYNTAX_STYLE_MARKDOWN;
                case "cc", "c++", "hh", "hxx", "ipp", "ino", "cu", "cuh", "mm" -> SYNTAX_STYLE_CPLUSPLUS;
                case "csx" -> SYNTAX_STYLE_CSHARP;
                // Closest available tokenizers for comments, strings, numbers and common control flow.
                case "m", "zig" -> SYNTAX_STYLE_C;
                case "swift" -> SYNTAX_STYLE_KOTLIN;
                case "diff", "patch" -> PreviewTokens.DIFF;
                case "sbt", "sc" -> SYNTAX_STYLE_SCALA;
                case "vbs" -> SYNTAX_STYLE_VISUAL_BASIC;
                case "pyi", "pyw", "pyx" -> SYNTAX_STYLE_PYTHON;
                case "rake", "gemspec" -> SYNTAX_STYLE_RUBY;
                case "mk" -> SYNTAX_STYLE_MAKEFILE;
                case "phtml", "php3", "php4", "php5", "php7", "php8" -> SYNTAX_STYLE_PHP;
                case "ddl", "dml", "pgsql", "psql" -> SYNTAX_STYLE_SQL;
                default -> FileTypeUtil.get().guessContentType(new File(file));
            };
        };
    }

    static RSyntaxTextArea create(String name, boolean editable) {
        var editor = new RSyntaxTextArea();
        String style = syntax(name);
        PreviewTokens.install(editor, style);
        editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.max(13, UIManager.getFont("Label.font").getSize())));
        editor.setMargin(new Insets(8, 10, 8, 10));
        editor.setCodeFoldingEnabled(editable && !PreviewTokens.LOG.equals(style));
        editor.setMarkOccurrences(false);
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
            Color selection = UIManager.getColor("JLShell.textSelection");
            palette.selectionBG = selection != null ? selection : color("popupSelection", "TextArea.selectionBackground");
            palette.selectionFG = palette.caretColor;
            palette.useSelectionFG = true;
            palette.currentLineHighlight = color("formRaised", "Panel.background");
            palette.markAllHighlightColor = new Color(dark ? 0x584117 : 0xffe697);
            palette.gutterBackgroundColor = background;
            palette.gutterBorderColor = color("border", "controlShadow");
            palette.lineNumberColor = color("secondary", "Label.foreground");
            palette.currentLineNumberColor = color("formLink", "Label.foreground");
            palette.foldIndicatorBG = background;
            palette.foldIndicatorFG = palette.lineNumberColor;
            palette.foldIndicatorArmedFG = palette.currentLineNumberColor;
            var scheme = palette.scheme;
            var comment = new Color(dark ? 0xa2adbd : 0x657184);
            var string = new Color(dark ? 0xaad49a : 0x237545);
            scheme.getStyle(Token.COMMENT_EOL).foreground = comment;
            scheme.getStyle(Token.COMMENT_MULTILINE).foreground = comment;
            scheme.getStyle(Token.COMMENT_DOCUMENTATION).foreground = comment;
            scheme.getStyle(Token.LITERAL_STRING_DOUBLE_QUOTE).foreground = string;
            scheme.getStyle(Token.LITERAL_CHAR).foreground = string;
            scheme.getStyle(Token.VARIABLE).foreground = new Color(dark ? 0xbeb0fa : 0x7545ac);
            scheme.getStyle(Token.RESERVED_WORD).foreground = new Color(dark ? 0x85b7ff : 0x2255ad);
            scheme.getStyle(Token.LITERAL_NUMBER_DECIMAL_INT).foreground = new Color(dark ? 0xefb974 : 0x945307);
            scheme.getStyle(Token.ANNOTATION).foreground = new Color(dark ? 0xc9adff : 0x7945a9);
            PreviewTokens.theme(palette.scheme, editor.getSyntaxEditingStyle(), dark);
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
