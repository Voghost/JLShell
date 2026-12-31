package com.jlshell.preview;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.List;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.fife.ui.rsyntaxtextarea.*;
import org.junit.jupiter.api.Test;
import static org.fife.ui.rsyntaxtextarea.SyntaxConstants.*;
import static org.junit.jupiter.api.Assertions.*;

final class EditorSyntaxTest {
    @Test void syntaxFontsPreserveCjkFallbackAndZoomOnThemeChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var editor = CodeEditors.create("sysdetect.py", true);
            editor.setText("# 中文注释\nprint('配置')");
            CodeEditors.scroll(editor);
            var dialog = new java.awt.Font(java.awt.Font.DIALOG, java.awt.Font.PLAIN, 13);
            String family = System.getProperty("os.name").startsWith("Windows") ? "Consolas" : "Menlo";
            CodeEditors.font(editor, new com.jlshell.plugin.api.ui.FontSpec(family, 15));
            CodeEditors.theme(editor);
            assertEquals(15, editor.getFont().getSize());
            if (dialog.canDisplay('中')) {
                assertTrue(editor.getFont().canDisplay('中'));
                for (var style : editor.getSyntaxScheme().getStyles()) {
                    if (style != null && style.font != null) assertTrue(style.font.canDisplay('中'), style.font.toString());
                }
            }
            var key = javax.swing.KeyStroke.getKeyStroke("ctrl EQUALS");
            editor.getActionForKeyStroke(key).actionPerformed(null);
            assertEquals(16, editor.getFont().getSize());
            editor.getActionForKeyStroke(javax.swing.KeyStroke.getKeyStroke("ctrl 0")).actionPerformed(null);
            assertEquals(15, editor.getFont().getSize());
        });
    }

    @Test void textSelectionTracksHostThemeChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var previous = UIManager.get("JLShell.textSelection");
            try {
                var editor = CodeEditors.create("sample.java", true);
                for (var tint : List.of(new Color(0x344777), new Color(0xc8dafa))) {
                    UIManager.put("JLShell.textSelection", tint);
                    CodeEditors.theme(editor);
                    assertEquals(tint, editor.getSelectionColor());
                    assertEquals(editor.getForeground(), editor.getSelectedTextColor());
                }
            } finally { UIManager.put("JLShell.textSelection", previous); }
        });
    }

    @Test void selectedPreviewToolsKeepTheHostIconColor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var old = UIManager.get("JLShell.icon");
            try {
                var neutral = new Color(0xb5b7bd);
                UIManager.put("JLShell.icon", neutral);
                var button = new javax.swing.JToggleButton();
                button.setSelected(true);
                for (var glyph : PreviewBar.Glyph.values()) {
                    var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
                    var g = image.createGraphics();
                    try {
                        g.scale(2, 2);
                        glyph.paintIcon(button, g, 0, 0);
                    } finally { g.dispose(); }
                    assertTrue(java.util.Arrays.stream(image.getRGB(0, 0, 32, 32, null, 0, 32))
                            .anyMatch(pixel -> pixel == neutral.getRGB()), glyph.name());
                }
            } finally { UIManager.put("JLShell.icon", old); }
        });
    }

    @Test void fileSearchAllowsOverlappingLastHitAndHonorsBlockBoundary() throws Exception {
        var pattern = new LiteralSearch("aBa");
        assertEquals(0, pattern.find("Ababa", 5, true));
        assertEquals(2, pattern.find("Ababa", 5, false));
        assertEquals(0, pattern.find("Ababa", 2, false));
        assertEquals(-1, pattern.find("Ababa", 0, true));
        var offsets = new java.util.ArrayList<Integer>();
        pattern.forEachMatch("Ababa aBA", offsets::add);
        assertEquals(List.of(0, 6), offsets);
    }

    @Test void recognizesDotfilesExtensionsAndRotatedLogs() {
        assertEquals(SYNTAX_STYLE_UNIX_SHELL, CodeEditors.syntax("/home/user/.zshrc"));
        assertEquals(SYNTAX_STYLE_PYTHON, CodeEditors.syntax("TYPES.PYI"));
        assertEquals(SYNTAX_STYLE_JAVASCRIPT, CodeEditors.syntax("app.mjs"));
        assertEquals(SYNTAX_STYLE_TYPESCRIPT, CodeEditors.syntax("index.TSX"));
        assertEquals(SYNTAX_STYLE_JSON_WITH_COMMENTS, CodeEditors.syntax("theme.jsonc"));
        assertEquals(SYNTAX_STYLE_DOCKERFILE, CodeEditors.syntax("Dockerfile.dev"));
        assertEquals(SYNTAX_STYLE_ENV, CodeEditors.syntax(".env.production"));
        assertEquals(SYNTAX_STYLE_XML, CodeEditors.syntax("icon.SVG"));
        assertEquals(PreviewTokens.CONFIG, CodeEditors.syntax("nginx.conf"));
        assertEquals(PreviewTokens.CONFIG, CodeEditors.syntax("app.service"));
        assertEquals(PreviewTokens.CONFIG, CodeEditors.syntax("Cargo.toml"));
        for (String name : List.of("auth.log", "server.LOG.2", "app.log-2026-01-01", "syslog.1", "messages",
                "catalina.out", "/var/log/secure", "access_log", "mysql.err", "events.trace", "worker.log.txt")) {
            assertTrue(CodeEditors.isLog(name), name);
            assertEquals(PreviewTokens.LOG, CodeEditors.syntax(name));
        }
        for (String name : List.of("app.log.gz", "catalog", "log.java", "audio.wav")) assertFalse(CodeEditors.isLog(name), name);
        assertTrue(CodeEditors.isText("Main.JAVA"));
        assertTrue(CodeEditors.isText("Readme"));
        assertFalse(CodeEditors.isText("picture.png"));
    }

    @Test void diffSeparatesFileChangesAndHunks() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var editor = CodeEditors.create("foo.patch", false);
            editor.setText("@@ -1 +1 @@\n-old\n+added");
            assertEquals(Token.ANNOTATION, editor.getTokenListForLine(0).getType());
            assertEquals(Token.ERROR_IDENTIFIER, editor.getTokenListForLine(1).getType());
            assertEquals(Token.FUNCTION, editor.getTokenListForLine(2).getType());
        });
    }

    @Test void logLevelsAndTimestampsUseSeparateReadableThemeColors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var editor = CodeEditors.create("test.log", false);
            var saved = UIManager.get("JLShell.formBackground");
            try {
                for (var background : List.of(Color.WHITE, Color.BLACK)) {
                    UIManager.put("JLShell.formBackground", background);
                    CodeEditors.theme(editor);
                    editor.setText("2026-12-20T09:05:55.876Z [INFO] ready\n[warn] [DEBUG] error FATAL trace info_count");
                    var colors = new HashSet<Color>();
                    for (int i = 0; i < 2; i++) {
                        for (var token = editor.getTokenListForLine(i); token.isPaintable(); token = token.getNextToken()) {
                            assertTrue(editor.getText().startsWith(token.getLexeme(), token.getOffset()));
                            if (token.getType() != Token.IDENTIFIER) {
                                assertFalse(token.getLexeme().contains("info_count"));
                                colors.add(editor.getForegroundForToken(token));
                            }
                        }
                    }
                    assertEquals(7, colors.size());
                    assertEquals(0, editor.getHighlighter().getHighlights().length);
                }
            } finally { UIManager.put("JLShell.formBackground", saved); }
        });
    }

    @Test void vimAndConfigUseLocalTokenizers() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var editor = CodeEditors.create(".viminfo", true);
            editor.setText("# text\n|1,4\n:command\n");
            assertEquals(Token.COMMENT_EOL, editor.getTokenListForLine(0).getType());
            assertEquals(Token.ANNOTATION, editor.getTokenListForLine(1).getType());
            assertEquals(Token.LITERAL_NUMBER_DECIMAL_INT, editor.getTokenListForLine(1).getNextToken().getType());
            editor = CodeEditors.create("app.service", false);
            editor.setText("[Unit]\nDescription=\"File preview\"\n# comment");
            assertEquals(Token.ANNOTATION, editor.getTokenListForLine(0).getType());
            assertEquals(Token.RESERVED_WORD, editor.getTokenListForLine(1).getType());
            assertEquals(Token.COMMENT_EOL, editor.getTokenListForLine(2).getType());
        });
    }

    @Test void searchPaintsAndNavigatesWithoutPerHitSwingPositions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var image = new BufferedImage(360, 100, BufferedImage.TYPE_INT_ARGB);
            var editor = new RSyntaxTextArea() {
                @Override public java.awt.Graphics getGraphics() { return image.createGraphics(); }
            };
            PreviewTokens.install(editor, PreviewTokens.LOG);
            editor.setText("INFO +测试\ninfo +测试\ninFo done");
            editor.setCaretPosition(0);
            editor.setSize(360, 100);
            assertEquals(3, SearchHighlights.mark(editor, "info"));
            var graphics = image.createGraphics();
            editor.setMarkAllHighlightColor(Color.PINK);
            try { editor.paint(graphics); } finally { graphics.dispose(); }
            assertTrue(java.util.Arrays.stream(image.getRGB(0, 0, 360, 100, null, 0, 360))
                    .anyMatch(pixel -> pixel == Color.PINK.getRGB()));
            assertEquals(1, SearchHighlights.select(editor, true));
            assertEquals(3, SearchHighlights.select(editor, false));
            assertEquals("inFo", editor.getSelectedText());
            assertFalse(SearchHighlights.selectOnPage(editor, true));
            assertTrue(SearchHighlights.selectOnPage(editor, false));
            assertEquals("info", editor.getSelectedText());
            assertEquals(2, SearchHighlights.mark(editor, "+测试"));
            assertEquals(0, SearchHighlights.mark(editor, ""));
            editor.setText("a".repeat(65536));
            editor.setCaretPosition(0);
            assertEquals(65536, SearchHighlights.mark(editor, "a"));
            assertEquals(1, editor.getHighlighter().getHighlights().length);
            assertEquals(32768, SearchHighlights.mark(editor, "aa"));
            assertEquals(1, editor.getHighlighter().getHighlights().length);
            assertEquals(0, SearchHighlights.mark(editor, ""));
            assertEquals(0, editor.getHighlighter().getHighlights().length);
        });
    }
}
