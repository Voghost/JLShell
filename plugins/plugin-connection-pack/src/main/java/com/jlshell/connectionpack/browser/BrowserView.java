package com.jlshell.connectionpack.browser;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.Element;
import javax.swing.text.StyleConstants;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.ImageView;
import javax.swing.text.html.InlineView;

/** A static web reader, isolated per tab. Never delegates navigation or image fetching to Swing. */
public final class BrowserView extends JPanel implements AutoCloseable {
    private final boolean zh;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("connection-pack-http").factory());
    private final List<URI> history = new ArrayList<>();
    private final JTextField address = new JTextField();
    private final JEditorPane content = new JEditorPane();
    private final JLabel status = new JLabel(" ");
    private final JButton back;
    private final JButton forward;
    private final JButton reload;
    private int current = -1;
    private long revision;
    private Future<?> request;
    private boolean closed;

    public BrowserView(ConnectionEndpoint endpoint, Locale locale) {
        super(new BorderLayout(0, 8));
        zh = "zh".equals(locale.getLanguage());
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        var toolbar = new JPanel(new BorderLayout(8, 0));
        toolbar.setOpaque(false);
        var buttons = Box.createHorizontalBox();
        back = action("back", "‹", text("后退", "Back"), () -> visitHistory(-1));
        forward = action("forward", "›", text("前进", "Forward"), () -> visitHistory(1));
        reload = action("reload", "↻", text("刷新", "Reload"), () -> {
            if (request != null) cancel();
            else if (current < 0) navigate(address.getText(), -1);
            else visitHistory(0);
        });
        buttons.add(back);
        buttons.add(forward);
        buttons.add(reload);
        toolbar.add(buttons, BorderLayout.WEST);
        address.setName("browser.address");
        address.getAccessibleContext().setAccessibleName(text("网址", "Address"));
        address.addActionListener(event -> navigate(address.getText(), -1));
        toolbar.add(address);
        String visit = text("转到", "Go");
        toolbar.add(action("go", visit, visit, () -> navigate(address.getText(), -1)), BorderLayout.EAST);
        add(toolbar, BorderLayout.NORTH);
        content.setName("browser.document");
        content.setEditable(false);
        content.setMargin(new Insets(12, 20, 12, 20));
        content.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        content.setEditorKit(new StaticKit());
        content.addHyperlinkListener(event -> {
            if (event.getEventType() == HyperlinkEvent.EventType.ACTIVATED && event.getDescription() != null) {
                navigate(event.getDescription(), -1);
            }
        });
        var scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        add(scroll);
        status.putClientProperty("html.disable", true);
        status.setName("browser.status");
        add(status, BorderLayout.SOUTH);
        navigate(endpoint.target(), -1);
    }

    private String text(String chinese, String english) { return zh ? chinese : english; }

    private static JButton action(String id, String label, String hint, Runnable callback) {
        var button = new JButton(label);
        button.setName("browser." + id);
        button.setToolTipText(hint);
        button.getAccessibleContext().setAccessibleName(hint);
        if (label.length() == 1) {
            button.setFont(button.getFont().deriveFont(19f));
            button.putClientProperty("JButton.buttonType", "toolBarButton");
        }
        button.addActionListener(event -> callback.run());
        return button;
    }

    private void visitHistory(int offset) {
        int index = current + offset;
        if (index >= 0 && index < history.size()) navigate(history.get(index).toString(), index);
    }

    private void controls() {
        back.setEnabled(current > 0);
        forward.setEnabled(current >= 0 && current + 1 < history.size());
        reload.setText(request == null ? "↻" : "×");
        String hint = request == null ? text("刷新", "Reload") : text("停止", "Stop");
        reload.setToolTipText(hint);
        reload.getAccessibleContext().setAccessibleName(hint);
    }

    private void cancel() {
        revision++;
        if (request != null) request.cancel(true);
        request = null;
        content.setVisible(true);
        if (current >= 0) address.setText(history.get(current).toString());
        status.setText(text("已停止加载", "Loading stopped"));
        controls();
    }

    private void navigate(String input, int index) {
        if (closed) return;
        cancel();
        URI target;
        try {
            target = BrowserPage.address(input);
        } catch (IllegalArgumentException blocked) {
            status.setText(text("仅支持不含登录信息的 HTTP 或 HTTPS 地址", "Use an HTTP or HTTPS address without credentials."));
            return;
        }
        long ticket = revision;
        address.setText(target.toString());
        status.setText(text("正在加载网页…", "Loading page…"));
        content.setVisible(false);
        var linkColor = UIManager.getColor("Component.focusColor");
        request = worker.submit(() -> {
            try {
                var page = BrowserPage.load(target);
                var document = StaticKit.parse(page, linkColor);
                SwingUtilities.invokeLater(() -> {
                    if (revision != ticket || closed) return;
                    if (index < 0) {
                        history.subList(current + 1, history.size()).clear();
                        history.add(page.location());
                        if (history.size() > 64) history.removeFirst();
                        current = history.size() - 1;
                    } else {
                        history.set(index, page.location());
                        current = index;
                    }
                    content.setDocument(document);
                    content.setCaretPosition(0);
                    content.setVisible(true);
                    if (page.location().getFragment() != null) content.scrollToReference(page.location().getFragment());
                    address.setText(page.location().toString());
                    address.setCaretPosition(0);
                    status.setText("HTTP " + page.status() + "  ·  " + text("静态网页", "Static page")
                            + (page.title().isBlank() ? "" : "  ·  " + page.title()));
                    request = null;
                    controls();
                });
            } catch (Exception | LinkageError failure) {
                SwingUtilities.invokeLater(() -> {
                    if (revision != ticket || closed) return;
                    cancel();
                    status.setText(text("加载失败，请检查地址、证书、网络或页面类型。", "Check the address, certificate, network or page type."));
                });
            }
        });
        controls();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        cancel();
        history.clear();
        worker.shutdownNow();
    }

    private static final class StaticKit extends HTMLEditorKit {
        StaticKit() { setAutoFormSubmission(false); }

        static HTMLDocument parse(BrowserPage page, Color linkColor) throws Exception {
            var kit = new StaticKit();
            var document = (HTMLDocument) kit.createDefaultDocument();
            document.putProperty("images", page.images());
            document.putProperty("IgnoreCharsetDirective", Boolean.TRUE);
            var css = document.getStyleSheet();
            css.addRule("body { margin: 12px; }");
            css.addRule("p { margin-top: 6px; margin-bottom: 8px; }");
            css.addRule("td,th { padding: 4px; }");
            if (linkColor != null) css.addRule("a { color: #%06x; }".formatted(linkColor.getRGB() & 0xffffff));
            kit.read(new StringReader("<html><body>" + page.html() + "</body></html>"), document, 0);
            return document;
        }

        @Override public ViewFactory getViewFactory() {
            ViewFactory normal = super.getViewFactory();
            return element -> {
                Object tag = element.getAttributes().getAttribute(StyleConstants.NameAttribute);
                if (tag == HTML.Tag.IMG) return new Picture(element);
                // Keep the renderer passive even if Swing and jsoup interpret malformed markup differently.
                if (tag == HTML.Tag.OBJECT || tag == HTML.Tag.FRAME || tag == HTML.Tag.FRAMESET
                        || tag == HTML.Tag.APPLET || tag == HTML.Tag.FORM || tag == HTML.Tag.INPUT
                        || tag == HTML.Tag.TEXTAREA || tag == HTML.Tag.SELECT) return new InlineView(element);
                return normal.create(element);
            };
        }
    }

    /** Never resolve a resource URL from markup. All images came from the bounded HTTP loader. */
    private static final class Picture extends ImageView {
        private final BufferedImage bitmap;
        Picture(Element element) {
            super(element);
            Object images = element.getDocument().getProperty("images");
            Object key = element.getAttributes().getAttribute(HTML.Attribute.SRC);
            bitmap = images instanceof Map<?, ?> values && values.get(key) instanceof BufferedImage image ? image : null;
        }

        @Override public URL getImageURL() { return null; }
        @Override public float getPreferredSpan(int axis) {
            return bitmap == null ? 0 : axis == View.X_AXIS ? bitmap.getWidth() : bitmap.getHeight();
        }

        @Override public void paint(Graphics g, Shape allocation) {
            if (bitmap == null) return;
            var bounds = allocation.getBounds();
            int width = Math.min(bounds.width, bitmap.getWidth());
            g.drawImage(bitmap, bounds.x, bounds.y, width, width * bitmap.getHeight() / bitmap.getWidth(), null);
        }
    }
}
