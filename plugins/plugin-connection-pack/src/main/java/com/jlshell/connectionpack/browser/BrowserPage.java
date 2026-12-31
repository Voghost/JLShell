package com.jlshell.connectionpack.browser;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Only this worker performs I/O. Swing receives static markup and in-memory images. */
record BrowserPage(URI location, String title, String html, Map<String, BufferedImage> images, int status) {
    private static final int MAX_PAGE = 2 * 1024 * 1024;
    private static final int MAX_IMAGE = 768 * 1024;
    private static final Pattern CHARSET = Pattern.compile("(?i)charset\\s*=\\s*[\"']?([\\w.-]+)");
    private static final Safelist ELEMENTS = new Safelist()
            .addTags("a", "b", "br", "blockquote", "code", "dd", "div", "dl", "dt", "em", "h1", "h2", "h3",
                    "h4", "h5", "h6", "hr", "i", "img", "li", "ol", "p", "pre", "s", "small", "span", "strong",
                    "sub", "sup", "table", "tbody", "td", "th", "thead", "tr", "u", "ul")
            .addAttributes("a", "href", "name").addAttributes("img", "src", "alt");

    static URI address(String raw) {
        if (raw == null || raw.length() > 8192) throw new IllegalArgumentException();
        URI uri = URI.create(raw.strip());
        if ((!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || uri.toString().chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        return uri;
    }

    static BrowserPage load(URI target) throws IOException, InterruptedException {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            var response = fetch(client, target, null, System.nanoTime() + TimeUnit.SECONDS.toNanos(16));
            URI location = response.uri();
            String type = response.headers().firstValue("Content-Type").orElse("text/html");
            String mime = type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
            if (!Set.of("text/html", "application/xhtml+xml", "text/plain").contains(mime)) throw new IOException();
            var match = CHARSET.matcher(type);
            String charset = match.find() && Charset.isSupported(match.group(1)) ? match.group(1) : null;
            Document source;
            if (mime.equals("text/plain")) {
                source = Document.createShell(location.toString());
                source.body().appendElement("pre").text(new String(response.body(), Charset.forName(charset == null ? "UTF-8" : charset)));
            } else {
                source = Jsoup.parse(new ByteArrayInputStream(response.body()), charset, location.toString());
            }
            checkSize(source);
            source.select("script,style,object,embed,iframe,frame,applet,svg,canvas,video,audio,template,link,base").remove();
            source.select("article,section,main,header,footer,nav,aside,figure").tagName("div");
            var page = new Cleaner(ELEMENTS).clean(source);
            for (var link : page.select("a[href]")) {
                try {
                    link.attr("href", address(location.resolve(link.attr("href")).toString()).toASCIIString());
                } catch (IllegalArgumentException blocked) {
                    link.removeAttr("href");
                }
            }
            Map<String, BufferedImage> images = new HashMap<>();
            long imageDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
            int count = 0;
            for (var element : page.select("img")) {
                String src = element.attr("src");
                String alt = element.attr("alt");
                try {
                    if (!src.isBlank() && ++count <= 8 && System.nanoTime() < imageDeadline) {
                        var image = fetch(client, location.resolve(src), location, imageDeadline);
                        String id = "picture-" + count;
                        images.put(id, decode(image));
                        element.clearAttributes();
                        element.attr("src", id);
                        continue;
                    }
                } catch (IOException | RuntimeException ignored) {
                    // An unavailable image must not prevent reading the rest of the page.
                }
                element.replaceWith(new TextNode(alt));
            }
            String title = source.title();
            return new BrowserPage(location, title.substring(0, Math.min(title.length(), 160)),
                    page.body().html(), Map.copyOf(images), response.statusCode());
        } finally {
            client.shutdownNow();
        }
    }

    private static void checkSize(Document source) throws IOException {
        int nodes = 0;
        for (var it = source.nodeStream().iterator(); it.hasNext(); ) {
            if (++nodes > 24_000) throw new IOException();
            var node = it.next();
            int depth = 0;
            while ((node = node.parentNode()) != null) {
                if (++depth > 48) throw new IOException();
            }
        }
    }

    private static BufferedImage decode(HttpResponse<byte[]> response) throws IOException {
        if (response.statusCode() != 200) throw new IOException();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(response.body()))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException();
            var reader = readers.next();
            try {
                if (!Set.of("png", "jpeg", "gif").contains(reader.getFormatName().toLowerCase(Locale.ROOT))) throw new IOException();
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 4096 || height > 4096 || (long) width * height > 2_000_000) throw new IOException();
                var params = reader.getDefaultReadParam();
                int sample = (Math.max(width, height) + 899) / 900;
                params.setSourceSubsampling(sample, sample, 0, 0);
                return reader.read(0, params);
            } finally {
                reader.dispose();
            }
        }
    }

    private static HttpResponse<byte[]> fetch(HttpClient client, URI requested, URI imageOrigin, long deadline)
            throws IOException, InterruptedException {
        URI uri = address(requested.toString());
        for (int redirects = 0; redirects < 6; redirects++) {
            if (imageOrigin != null && !sameOrigin(uri, imageOrigin)) throw new IOException();
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new IOException();
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofNanos(remaining))
                    .header("User-Agent", "JLShell/ConnectionPack")
                    .header("Accept-Encoding", "identity")
                    .header("Accept", imageOrigin == null ? "text/html,application/xhtml+xml,text/plain" : "image/png,image/jpeg,image/gif")
                    .GET().build();
            var response = client.sendAsync(request, info -> new BoundedBody(imageOrigin == null ? MAX_PAGE : MAX_IMAGE));
            HttpResponse<byte[]> result;
            try {
                result = response.get(remaining, TimeUnit.NANOSECONDS);
            } catch (ExecutionException | TimeoutException error) {
                throw new IOException();
            } finally {
                if (!response.isDone()) response.cancel(true);
            }
            if (!Set.of(301, 302, 303, 307, 308).contains(result.statusCode())) return result;
            URI next = address(uri.resolve(result.headers().firstValue("Location").orElseThrow(IOException::new)).toString());
            if ("https".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(next.getScheme())) throw new IOException();
            uri = next;
        }
        throw new IOException();
    }

    private static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme()) && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() > 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Enforce the limit while streaming, including when no Content-Length was supplied. */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining;

        BoundedBody(int limit) { remaining = limit; }

        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            delegate.onSubscribe(value);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > remaining) {
                    subscription.cancel();
                    delegate.onError(new IOException());
                    return;
                }
                remaining -= buffer.remaining();
            }
            delegate.onNext(buffers);
        }

        @Override public void onError(Throwable throwable) { delegate.onError(throwable); }
        @Override public void onComplete() { delegate.onComplete(); }
    }
}
