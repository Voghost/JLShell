package com.jlshell.connectionpack.rdp;

import java.awt.event.KeyEvent;
import java.util.ArrayDeque;

import static java.awt.event.KeyEvent.*;

/** Bounded, ordered packets. Superseded motion is coalesced without dropping button transitions. */
final class RdpInput {
    private static final long RELEASE_ALL = 7L << 48;
    private final ArrayDeque<Long> words = new ArrayDeque<>();

    synchronized long poll() { return words.isEmpty() ? 0 : words.removeFirst(); }

    synchronized void reset() {
        words.clear();
        words.add(RELEASE_ALL);
    }

    private synchronized void add(long word) {
        if (words.size() >= 512) reset();
        words.addLast(word);
    }

    synchronized void pointer(int kind, int button, int x, int y) {
        if (kind == 1 && !words.isEmpty() && (words.getLast() >>> 48) == 1) words.removeLast();
        add(((long) kind << 48) | ((button & 0xffffL) << 32) | ((x & 0xffffL) << 16) | (y & 0xffffL));
    }

    void key(int scan, boolean pressed) {
        if (scan != 0) add(((pressed ? 5L : 6L) << 48) | ((long) scan << 32));
    }

    void text(int codePoint) {
        if (Character.isValidCodePoint(codePoint) && !Character.isISOControl(codePoint)) {
            add((8L << 48) | codePoint);
        }
    }

    static int scan(KeyEvent e) {
        int key = e.getKeyCode();
        boolean right = e.getKeyLocation() == KEY_LOCATION_RIGHT;
        boolean pad = e.getKeyLocation() == KEY_LOCATION_NUMPAD;
        if (key >= VK_A && key <= VK_Z) {
            int row = "QWERTYUIOP".indexOf(key);
            if (row >= 0) return 0x10 + row;
            row = "ASDFGHJKL".indexOf(key);
            return row >= 0 ? 0x1e + row : 0x2c + "ZXCVBNM".indexOf(key);
        }
        if (key >= VK_1 && key <= VK_9) return key - VK_1 + 2;
        if (key >= VK_F1 && key <= VK_F10) return key - VK_F1 + 0x3b;
        return switch (key) {
            case VK_ESCAPE -> 1;
            case VK_0 -> 0x0b;
            case VK_MINUS -> 0x0c;
            case VK_EQUALS -> 0x0d;
            case VK_BACK_SPACE -> 0x0e;
            case VK_TAB -> 0x0f;
            case VK_OPEN_BRACKET -> 0x1a;
            case VK_CLOSE_BRACKET -> 0x1b;
            case VK_ENTER -> pad ? 0xe01c : 0x1c;
            case VK_CONTROL -> right ? 0xe01d : 0x1d;
            case VK_SEMICOLON -> 0x27;
            case VK_QUOTE -> 0x28;
            case VK_BACK_QUOTE -> 0x29;
            case VK_SHIFT -> right ? 0x36 : 0x2a;
            case VK_BACK_SLASH -> 0x2b;
            case VK_COMMA -> 0x33;
            case VK_PERIOD -> 0x34;
            case VK_SLASH -> 0x35;
            case VK_MULTIPLY -> 0x37;
            case VK_ALT -> right ? 0xe038 : 0x38;
            case VK_ALT_GRAPH -> 0xe038;
            case VK_SPACE -> 0x39;
            case VK_CAPS_LOCK -> 0x3a;
            case VK_NUM_LOCK -> 0x45;
            case VK_SCROLL_LOCK -> 0x46;
            case VK_NUMPAD7 -> 0x47;
            case VK_NUMPAD8, VK_KP_UP -> 0x48;
            case VK_NUMPAD9 -> 0x49;
            case VK_SUBTRACT -> 0x4a;
            case VK_NUMPAD4, VK_KP_LEFT -> 0x4b;
            case VK_NUMPAD5 -> 0x4c;
            case VK_NUMPAD6, VK_KP_RIGHT -> 0x4d;
            case VK_ADD -> 0x4e;
            case VK_NUMPAD1 -> 0x4f;
            case VK_NUMPAD2, VK_KP_DOWN -> 0x50;
            case VK_NUMPAD3 -> 0x51;
            case VK_NUMPAD0 -> 0x52;
            case VK_DECIMAL -> 0x53;
            case VK_F11 -> 0x57;
            case VK_F12 -> 0x58;
            case VK_DIVIDE -> 0xe035;
            case VK_HOME -> 0xe047;
            case VK_UP -> 0xe048;
            case VK_PAGE_UP -> 0xe049;
            case VK_LEFT -> 0xe04b;
            case VK_RIGHT -> 0xe04d;
            case VK_END -> 0xe04f;
            case VK_DOWN -> 0xe050;
            case VK_PAGE_DOWN -> 0xe051;
            case VK_INSERT -> 0xe052;
            case VK_DELETE -> 0xe053;
            case VK_WINDOWS, VK_META -> right ? 0xe05c : 0xe05b;
            case VK_CONTEXT_MENU -> 0xe05d;
            default -> 0;
        };
    }
}
