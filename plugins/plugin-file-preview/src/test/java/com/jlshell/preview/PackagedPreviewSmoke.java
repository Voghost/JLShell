package com.jlshell.preview;

import java.util.Base64;
import java.util.List;
import java.util.ServiceLoader;
import javax.imageio.spi.ImageReaderSpi;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.TokenMakerFactory;

/** Run separately after shade so normal Maven dependencies cannot mask missing classes. */
public final class PackagedPreviewSmoke {
    public static void main(String[] args) throws Exception {
        var gb = java.nio.charset.Charset.forName("GB18030");
        if (!gb.equals(TextEncoding.resolve("中文配置".getBytes(gb), null, false))) {
            throw new AssertionError("Missing GB18030 detection");
        }
        var factory = TokenMakerFactory.getDefaultInstance();
        var plain = factory.getTokenMaker(SyntaxConstants.SYNTAX_STYLE_NONE).getClass();
        for (String key : factory.keySet()) {
            if (!SyntaxConstants.SYNTAX_STYLE_NONE.equals(key) && factory.getTokenMaker(key).getClass() == plain) {
                throw new AssertionError("Missing syntax tokenizer for " + key);
            }
        }
        var readers = ServiceLoader.load(ImageReaderSpi.class).stream()
                .map(provider -> provider.get().getClass().getSimpleName()).toList();
        if (!readers.containsAll(List.of("BMPImageReaderSpi", "JPEGImageReaderSpi", "TIFFImageReaderSpi",
                "WebPImageReaderSpi", "ICOImageReaderSpi", "CURImageReaderSpi", "BigTIFFImageReaderSpi"))) {
            throw new AssertionError("Incomplete ImageIO services " + readers);
        }
        // An 8 by 6 lossless WebP exercises a codec unavailable in stock ImageIO.
        var webp = Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4TBYAAAAvB0ABAAdQvWbVu/8BgCD8b5uI6H8I");
        var picture = ImagePreview.decode(webp);
        if (picture.width() != 8 || picture.height() != 6) throw new AssertionError("WebP decode failed");
        if (!TextDiff.compare("a\nb", "a\nx\nb").equals(List.of(new TextDiff.Change(1, 0, 1, 1)))) {
            throw new AssertionError("Line comparison failed");
        }
        System.out.println("Verified preview JAR with " + factory.keySet().size() + " tokenizers, "
                + readers.size() + " image providers and line diff");
    }
}
