package com.jlshell.ui.support;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.GraphicsEnvironment;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.zip.CRC32;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 延迟注册终端使用的 AWT Nerd Font。 */
public final class BundledFontLoader {

    private static final Logger log = LoggerFactory.getLogger(BundledFontLoader.class);

    public static final String BUNDLED_FONT_FAMILY = "SauceCodePro Nerd Font Mono";

    private static final Object AWT_LOCK = new Object();
    private static final String FONT_PAIR = "/fonts/SauceCodeProNerdFontMono.v1.pair";
    private static volatile boolean awtRegistered = false;

    private BundledFontLoader() {}

    /** AWT may register the short TTF family instead of the typographic family. */
    public static Font regularFont(int size) {
        ensureAwtRegistered();
        var font = new Font(BUNDLED_FONT_FAMILY, Font.PLAIN, size);
        return Font.DIALOG.equals(font.getFamily(Locale.ROOT)) ? new Font("SauceCodePro NFM", Font.PLAIN, size) : font;
    }

    /**
     * 首次创建终端时调用：把 TTF 注册到 AWT GraphicsEnvironment，
     * 让 JediTerm (Swing) 能按 family 名找到 Nerd Font。
     * 双检锁保证只注册一次，后续调用直接返回。
     */
    public static void ensureAwtRegistered() {
        if (awtRegistered) return;
        synchronized (AWT_LOCK) {
            if (awtRegistered) return;
            try (var pair = BundledFontLoader.class.getResourceAsStream(FONT_PAIR)) {
                if (pair == null) {
                    registerAwtFont("/fonts/SauceCodeProNerdFontMono-Regular.ttf");
                    registerAwtFont("/fonts/SauceCodeProNerdFontMono-Bold.ttf");
                } else {
                    for (byte[] font : readPair(pair)) {
                        registerAwtFont(new ByteArrayInputStream(font));
                    }
                }
                log.debug("Loaded bundled terminal fonts");
            } catch (Exception e) {
                log.warn("Error registering bundled terminal fonts", e);
            }
            awtRegistered = true;
        }
    }

    // Mirrors pack_fonts in slim_distribution.py. Read only on first terminal or icon use.
    static byte[][] readPair(InputStream stream) throws IOException {
        var input = new DataInputStream(stream);
        int regular = input.readInt(), bold = input.readInt(), checksum = input.readInt();
        int limit = 8 * 1024 * 1024;
        if (regular <= 0 || bold <= 0 || regular > limit || bold > limit) {
            throw new IOException("Invalid bundled font sizes");
        }
        byte[][] fonts = {new byte[regular], new byte[bold]};
        int block = 24 * 1024;
        for (int offset = 0; offset < Math.max(regular, bold); offset += block) {
            for (byte[] font : fonts) {
                if (offset < font.length) input.readFully(font, offset, Math.min(block, font.length - offset));
            }
        }
        var crc = new CRC32();
        for (byte[] font : fonts) crc.update(font);
        if ((int) crc.getValue() != checksum || input.read() != -1) {
            throw new IOException("Corrupt bundled fonts");
        }
        return fonts;
    }

    private static void registerAwtFont(InputStream stream) throws IOException, FontFormatException {
        var font = Font.createFont(Font.TRUETYPE_FONT, stream);
        GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(font);
        log.debug("AWT font registered: {}", font.getFontName());
    }

    private static void registerAwtFont(String resourcePath) {
        try (InputStream is = BundledFontLoader.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                log.warn("Bundled font not found for AWT: {}", resourcePath);
                return;
            }
            registerAwtFont(is);
        } catch (Exception e) {
            log.warn("Error registering AWT font: {}", resourcePath, e);
        }
    }
}
