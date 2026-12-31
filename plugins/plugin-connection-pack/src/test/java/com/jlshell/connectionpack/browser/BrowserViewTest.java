package com.jlshell.connectionpack.browser;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

class BrowserViewTest {
    private static final class Site implements AutoCloseable {
        final HttpServer server;
        final String url;
        final AtomicInteger pictures = new AtomicInteger();
        final AtomicInteger forbidden = new AtomicInteger();
        final AtomicInteger visits = new AtomicInteger();

        Site() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            url = "http://127.0.0.1:" + server.getAddress().getPort();
            server.createContext("/home", exchange -> {
                visits.incrementAndGet();
                String page = """
                        <title>测试页</title>
                        <style>p { background: url('/forbidden'); }</style>
                        <script src='/forbidden'></script>
                        <object data='/forbidden'>inactive</object>
                        <iframe src='/forbidden'></iframe>
                        <p style='background:url(/forbidden)'>欢迎使用 JLShell</p>
                        <a href='/next'>Next</a>
                        <a href='file:///forbidden'>File</a>
                        <a href='javascript:void(0)'>Script</a>
                        <img src='/picture' alt='Red'>
                        <img src='data:image/png;base64,AA==' alt='Inline'>
                        <img src='http://localhost:%d/forbidden' alt='Cross-origin'>
                        <img src='file:///forbidden' alt='Disk'>
                        """.formatted(server.getAddress().getPort());
                body(exchange, "text/html; charset=utf-8", page.getBytes(StandardCharsets.UTF_8));
            });
            server.createContext("/next", exchange -> body(exchange, "text/plain", "Second page".getBytes(StandardCharsets.UTF_8)));
            server.createContext("/picture", exchange -> {
                pictures.incrementAndGet();
                var picture = new BufferedImage(32, 16, BufferedImage.TYPE_INT_RGB);
                for (int x = 0; x < 32; x++) for (int y = 0; y < 16; y++) picture.setRGB(x, y, 0xffff0000);
                var bytes = new ByteArrayOutputStream();
                ImageIO.write(picture, "png", bytes);
                body(exchange, "image/png", bytes.toByteArray());
            });
            server.createContext("/forbidden", exchange -> {
                forbidden.incrementAndGet();
                body(exchange, "text/plain", new byte[0]);
            });
            server.createContext("/start", exchange -> redirect(exchange, "/home"));
            server.createContext("/blocked", exchange -> redirect(exchange, "file:///forbidden"));
            server.createContext("/cycle", exchange -> redirect(exchange, "/cycle"));
            server.createContext("/large", exchange -> body(exchange, "text/plain", new byte[2 * 1024 * 1024 + 1]));
            server.createContext("/deep", exchange -> body(exchange, "text/html", "<div>".repeat(60).getBytes(StandardCharsets.UTF_8)));
            server.start();
        }

        private void redirect(HttpExchange exchange, String location) throws IOException {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", location);
                exchange.sendResponseHeaders(302, -1);
            }
        }

        private void body(HttpExchange exchange, String type, byte[] bytes) throws IOException {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", type);
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(bytes);
            }
        }

        @Override public void close() { server.stop(0); }
    }

    @Test void fetchesAndCleansHtmlAndLoadsOnlySameOriginBitmaps() throws Exception {
        try (var site = new Site()) {
            var page = BrowserPage.load(URI.create(site.url + "/start"));
            assertEquals(site.url + "/home", page.location().toString());
            assertEquals("测试页", page.title());
            assertTrue(page.html().contains("欢迎使用 JLShell"));
            assertTrue(page.html().contains("href=\"" + site.url + "/next\""));
            for (String bad : List.of("<script", "javascript:", "<iframe", "data:", "<object", "style=", "file:", "/forbidden")) {
                assertFalse(page.html().contains(bad), bad);
            }
            assertEquals(0, site.forbidden.get());
            assertEquals(1, site.pictures.get());
            assertEquals(1, page.images().size());
            assertEquals(0xffff0000, page.images().values().iterator().next().getRGB(0, 0));
        }
    }

    @Test void rejectsUnsafeProtocolsCredentialsRedirectCyclesAndOversizedResponses() throws Exception {
        for (String target : List.of("file:///tmp/no", "jar:file:///no", "javascript:void(0)", "data:text/html,hi",
                "https://user@host/", "http://host:65536/", "http:///relative")) {
            assertThrows(IllegalArgumentException.class, () -> BrowserPage.address(target));
        }
        try (var site = new Site()) {
            assertThrows(IllegalArgumentException.class, () -> BrowserPage.load(URI.create(site.url + "/blocked")));
            assertThrows(IOException.class, () -> BrowserPage.load(URI.create(site.url + "/cycle")));
            assertThrows(IOException.class, () -> BrowserPage.load(URI.create(site.url + "/large")));
            assertThrows(IOException.class, () -> BrowserPage.load(URI.create(site.url + "/deep")));
        }
    }

    @Test void rendersInSwingAndFollowsLinksWithHistoryAndReload() throws Exception {
        try (var site = new Site()) {
            var view = edt(() -> new BrowserView(new ConnectionEndpoint("browser", site.url + "/home", 0, ""), Locale.CHINA));
            try {
                await(view, site.url + "/home");
                edt(() -> {
                    var pane = (JEditorPane) find(view, "browser.document");
                    String text = pane.getDocument().getText(0, pane.getDocument().getLength());
                    assertTrue(text.contains("欢迎使用 JLShell"));
                    pane.setSize(650, 440);
                    var paint = new BufferedImage(650, 440, BufferedImage.TYPE_INT_RGB);
                    var graphics = paint.createGraphics();
                    try { pane.paint(graphics); } finally { graphics.dispose(); }
                    int red = 0;
                    for (int y = 0; y < 440; y++) for (int x = 0; x < 650; x++) if (paint.getRGB(x, y) == 0xffff0000) red++;
                    assertTrue(red >= 32 * 16);
                    var link = pane.modelToView2D(text.indexOf("Next") + 1);
                    pane.dispatchEvent(new MouseEvent(pane, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
                            0, (int) link.getX() + 1, (int) link.getCenterY(), 1, false, MouseEvent.BUTTON1));
                    return null;
                });
                await(view, site.url + "/next");
                click(view, "back");
                await(view, site.url + "/home");
                click(view, "reload");
                await(view, site.url + "/home");
                assertEquals(3, site.visits.get());
                click(view, "forward");
                await(view, site.url + "/next");
                assertEquals(0, site.forbidden.get());
            } finally {
                edt(() -> { view.close(); view.close(); return null; });
            }
        }
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        var call = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(call);
        return call.get();
    }

    private static void click(BrowserView view, String button) throws Exception {
        edt(() -> { ((JButton) find(view, "browser." + button)).doClick(0); return null; });
    }

    private static void await(BrowserView view, String url) throws Exception {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < limit) {
            if (edt(() -> ((JTextField) find(view, "browser.address")).getText().equals(url)
                    && ((JLabel) find(view, "browser.status")).getText().startsWith("HTTP 200"))) return;
            Thread.sleep(20);
        }
        fail("Navigation timed out");
    }

    private static Component find(Container root, String name) {
        for (var child : root.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container nested) {
                var found = find(nested, name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
