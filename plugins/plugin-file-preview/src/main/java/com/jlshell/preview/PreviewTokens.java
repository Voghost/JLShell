package com.jlshell.preview;

import java.awt.Color;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.text.Segment;
import org.fife.ui.rsyntaxtextarea.*;

/** Per-document lexers. A multiline state scan need not tokenize a whole page of independent log lines. */
final class PreviewTokens extends TokenMakerBase {
    static final String LOG = "text/log";
    static final String VIM = "text/vim";
    static final String CONFIG = "text/config";
    static final String DIFF = "text/diff";
    private static final Set<String> TYPES = Set.of(LOG, VIM, CONFIG, DIFF);

    private static final Pattern LOG_FIELDS = Pattern.compile(
            "(?<![a-z0-9_])(trace|debug|info|notice|warn(?:ing)?|err(?:or)?|severe|fatal|panic|crit(?:ical)?|alert|emerg(?:ency)?)(?![a-z0-9_])"
            + "|(?<!\\d)(?:(?:\\d{4}[-/]\\d{2}[-/]\\d{2}[T ]|[A-Z]{3} {1,2}\\d{1,2} |\\d{2}/[A-Z]{3}/\\d{4}:)?"
            + "\\d{2}:\\d{2}:\\d{2}(?:[.,]\\d{1,9})?(?:Z|[+-]\\d{2}:?\\d{2})?)", Pattern.CASE_INSENSITIVE);

    // Use bounded line-only alternatives. Do not parse or evaluate commands, interpolation or embedded markup.
    private static final Pattern SETTINGS = Pattern.compile(
            "(#[^\\n]*|^\\s*;[^\\n]*)|(^\\s*\\[[^\\]\\n]+])|(^\\s*[a-zA-Z_][\\w.:-]*)"
            + "|(\"[^\"\\n]*\"|'[^'\\n]*')|\\b(true|false|on|off|yes|no|none)\\b|\\b\\d+(?:[.]\\d+)?[a-z]*\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern VIM_FIELDS = Pattern.compile(
            "(^\\s*[#\"][^\\n]*)|(^[|:>/~@'!%=<])|(^\\s*\\*?[a-zA-Z_][\\w!]*)"
            + "|(\"[^\"\\n]*\"|'[^'\\n]*')|\\b(true|false)\\b|\\b\\d+\\b", Pattern.CASE_INSENSITIVE);

    private final boolean log;
    private final boolean diff;
    private final Pattern pattern;

    private PreviewTokens(String style) {
        log = LOG.equals(style);
        diff = DIFF.equals(style);
        pattern = log ? LOG_FIELDS : VIM.equals(style) ? VIM_FIELDS : SETTINGS;
    }

    static void install(RSyntaxTextArea editor, String style) {
        if (TYPES.contains(style)) {
            var doc = (RSyntaxDocument) editor.getDocument();
            doc.setTokenMakerFactory(new TokenMakerFactory() {
                @Override protected TokenMaker getTokenMakerImpl(String type) {
                    return TYPES.contains(type) ? new PreviewTokens(type) : getDefaultInstance().getTokenMaker(type);
                }
                @Override public Set<String> keySet() { return TYPES; }
            });
        }
        editor.setSyntaxEditingStyle(style);
    }

    @Override public int getLastTokenTypeOnLine(Segment text, int initialTokenType) { return Token.NULL; }

    @Override public Token getTokenList(Segment text, int initialTokenType, int start) {
        resetTokenList();
        if (diff) {
            if (text.count > 0) {
                int token = switch (text.first()) {
                    case '+' -> Token.FUNCTION;
                    case '-' -> Token.ERROR_IDENTIFIER;
                    case '@' -> Token.ANNOTATION;
                    default -> Token.IDENTIFIER;
                };
                addToken(text.array, text.offset, text.offset + text.count - 1, token, start);
            }
            addNullToken();
            return firstToken;
        }
        Matcher fields = pattern.matcher(text);
        int cursor = 0;
        while (fields.find()) {
            if (cursor < fields.start())
                addToken(text.array, text.offset + cursor, text.offset + fields.start() - 1, Token.IDENTIFIER, start + cursor);
            int type = log ? level(fields.group(1)) : fieldType(fields);
            addToken(text.array, text.offset + fields.start(), text.offset + fields.end() - 1, type, start + fields.start());
            cursor = fields.end();
        }
        if (cursor < text.count) addToken(text.array, text.offset + cursor, text.offset + text.count - 1, Token.IDENTIFIER, start + cursor);
        addNullToken();
        return firstToken;
    }

    private static int fieldType(Matcher fields) {
        if (fields.start(1) >= 0) return Token.COMMENT_EOL;
        if (fields.start(2) >= 0) return Token.ANNOTATION;
        if (fields.start(3) >= 0) return Token.RESERVED_WORD;
        if (fields.start(4) >= 0) return Token.LITERAL_STRING_DOUBLE_QUOTE;
        if (fields.start(5) >= 0) return Token.LITERAL_BOOLEAN;
        return Token.LITERAL_NUMBER_DECIMAL_INT;
    }

    private static int level(String value) {
        if (value == null) return Token.LITERAL_NUMBER_DECIMAL_INT;
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "TRACE" -> Token.COMMENT_EOL;
            case "DEBUG" -> Token.VARIABLE;
            case "INFO", "NOTICE" -> Token.FUNCTION;
            case "WARN", "WARNING" -> Token.RESERVED_WORD;
            case "ERR", "ERROR", "SEVERE" -> Token.ERROR_IDENTIFIER;
            default -> Token.ERROR_CHAR;
        };
    }

    static void theme(SyntaxScheme scheme, String style, boolean dark) {
        if (!LOG.equals(style) && !DIFF.equals(style)) return;
        tint(scheme, Token.COMMENT_EOL, dark ? 0xabb4c5 : 0x586373);
        tint(scheme, Token.VARIABLE, dark ? 0xc5a3ff : 0x7939ba);
        tint(scheme, Token.FUNCTION, dark ? 0x66daad : 0x08704d);
        tint(scheme, Token.RESERVED_WORD, dark ? 0xffc56c : 0x975900);
        tint(scheme, Token.ERROR_IDENTIFIER, dark ? 0xff858d : 0xc02431);
        tint(scheme, Token.ERROR_CHAR, dark ? 0xff83c5 : 0xab135e);
        tint(scheme, Token.LITERAL_NUMBER_DECIMAL_INT, dark ? 0x91bbf6 : 0x345e97);
    }

    private static void tint(SyntaxScheme scheme, int type, int rgb) {
        var style = scheme.getStyle(type);
        style.background = null;
        style.foreground = new Color(rgb);
        style.underline = false;
    }
}
