package com.jlshell.preview;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ServiceRegistry;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.*;

final class ImagePreview extends JPanel implements AutoCloseable {
    record Decoded(BufferedImage image, int width, int height) {}
    private BufferedImage image;
    private double zoom = 1;
    private boolean fit = true;
    private final Canvas canvas = new Canvas();
    private final JScrollPane scroll = new JScrollPane(canvas);
    private final Box toolbar = Box.createHorizontalBox();
    private final JLabel scale = PreviewBar.muted("");
    private final JButton fitButton = PreviewBar.tool(PreviewBar.Glyph.FIT, "适应窗口");
    private final JButton actual = new JButton("100%");

    static Decoded decode(byte[] bytes) throws IOException {
        // Plugin-local providers avoid adding unloadable classes to the VM-global ImageIO registry.
        var registry = new ServiceRegistry(java.util.List.<Class<?>>of(ImageReaderSpi.class).iterator());
        try {
            var builtins = IIORegistry.getDefaultInstance().getServiceProviders(ImageReaderSpi.class, true);
            while (builtins.hasNext()) {
                var provider = builtins.next();
                if ("java.desktop".equals(provider.getClass().getModule().getName())) {
                    registry.registerServiceProvider(provider, ImageReaderSpi.class);
                }
            }
            for (var provider : ServiceLoader.load(ImageReaderSpi.class, ImagePreview.class.getClassLoader())) {
                registry.registerServiceProvider(provider, ImageReaderSpi.class);
            }
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var providers = registry.getServiceProviders(ImageReaderSpi.class, true);
                while (providers.hasNext()) {
                    var provider = providers.next();
                    input.seek(0);
                    if (provider.canDecodeInput(input)) {
                        input.seek(0);
                        return decode(provider.createReaderInstance(), input);
                    }
                }
                throw new IOException("图片格式无法识别或文件已损坏");
            }
        } finally { registry.deregisterAll(); }
    }
    private static Decoded decode(ImageReader reader, javax.imageio.stream.ImageInputStream input) throws IOException {
        try {
            reader.setInput(input, true, true);
            int width = reader.getWidth(0), height = reader.getHeight(0);
            if (width < 1 || height < 1 || (long) width * height > 40_000_000L) throw new IOException("图片尺寸过大");
            var parameters = reader.getDefaultReadParam();
            int sample = Math.max(1, (Math.max(width, height) + 4095) / 4096);
            parameters.setSourceSubsampling(sample, sample, 0, 0);
            return new Decoded(reader.read(0, parameters), width, height);
        } finally { reader.dispose(); }
    }
    ImagePreview(Decoded decoded) {
        super(new BorderLayout());
        image = decoded.image();
        var details = PreviewBar.strip(false);
        details.add(PreviewBar.muted(decoded.width() + " × " + decoded.height() + " px"
                + (image.getWidth() != decoded.width() ? " · 已优化预览分辨率" : "")));
        details.add(PreviewBar.muted("图片预览"), BorderLayout.EAST);
        add(details, BorderLayout.SOUTH);
        fitButton.addActionListener(e -> { fit = true; refresh(); });
        toolbar.add(fitButton);
        toolbar.add(Box.createHorizontalStrut(8));
        button(PreviewBar.Glyph.MINUS, "缩小", () -> changeZoom(1 / 1.25));
        scale.setHorizontalAlignment(SwingConstants.CENTER);
        var scaleSize = new Dimension(Math.max(50, scale.getFontMetrics(scale.getFont()).stringWidth("100%") + 8), 30);
        scale.setMinimumSize(scaleSize);
        scale.setMaximumSize(scaleSize);
        scale.setPreferredSize(scaleSize);
        toolbar.add(scale);
        button(PreviewBar.Glyph.PLUS, "放大", () -> changeZoom(1.25));
        toolbar.add(Box.createHorizontalStrut(8));
        actual.putClientProperty("jlshell.settingsControl", true);
        actual.setToolTipText("以预览原始尺寸显示");
        actual.addActionListener(e -> { fit = false; zoom = 1; refresh(); });
        toolbar.add(actual);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll);
        scroll.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) { if (fit) refresh(); }
        });
        refresh();
    }
    JComponent actions() { return toolbar; }

    private void button(PreviewBar.Glyph icon, String text, Runnable action) {
        var button = PreviewBar.tool(icon, text);
        button.addActionListener(event -> action.run()); toolbar.add(button);
    }
    private void changeZoom(double factor) { fit = false; zoom = Math.clamp(zoom * factor, 0.05, 8); refresh(); }
    private void refresh() {
        if (image == null) return;
        if (fit) {
            var size = scroll.getViewport().getExtentSize();
            zoom = Math.min(1, Math.min(Math.max(1, size.width - 24) / (double) image.getWidth(),
                    Math.max(1, size.height - 24) / (double) image.getHeight()));
        }
        scale.setText(Math.round(zoom * 100) + "%");
        fitButton.setSelected(fit);
        actual.setEnabled(fit || zoom != 1);
        canvas.setPreferredSize(new Dimension((int) (image.getWidth() * zoom) + 24, (int) (image.getHeight() * zoom) + 24));
        canvas.revalidate(); canvas.repaint();
    }
    private final class Canvas extends JPanel {
        @Override protected void paintComponent(Graphics graphics) {
            setBackground(CodeEditors.color("formBackground", "Panel.background"));
            super.paintComponent(graphics);
            if (image == null) return;
            var g = (Graphics2D) graphics.create();
            int width = Math.max(1, (int) (image.getWidth() * zoom)), height = Math.max(1, (int) (image.getHeight() * zoom));
            int x = Math.max(12, (getWidth() - width) / 2), y = Math.max(12, (getHeight() - height) / 2);
            Rectangle visible = g.getClipBounds().intersection(new Rectangle(x, y, width, height));
            int firstRow = Math.max(0, (visible.y - y) / 12 * 12);
            int firstCol = Math.max(0, (visible.x - x) / 12 * 12);
            Color tile = CodeEditors.color("formRaised", "Panel.background");
            Color alternate = CodeEditors.color("formBorder", "controlShadow");
            for (int row = firstRow; image.getColorModel().hasAlpha() && row < Math.min(height, visible.y + visible.height - y); row += 12) {
                for (int col = firstCol; col < Math.min(width, visible.x + visible.width - x); col += 12) {
                    g.setColor((row / 12 + col / 12) % 2 == 0 ? tile : alternate);
                    g.fillRect(x + col, y + row, Math.min(12, width - col), Math.min(12, height - row));
                }
            }
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, x, y, width, height, null); g.dispose();
        }
    }
    @Override public void close() { if (image != null) { image.flush(); image = null; } }
}
