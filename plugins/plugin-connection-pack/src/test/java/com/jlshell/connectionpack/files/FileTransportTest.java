package com.jlshell.connectionpack.files;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class FileTransportTest {
    @TempDir Path root;
    private static final byte[] CONTENT = {0, 1, 2, 10, 13, 127, -1};

    @Test void ftpNavigatesOverTheControlChannelAndTransfersBinaryOnPassiveSockets() throws Exception {
        var loopback = InetAddress.getByName("127.0.0.1");
        var uploaded = new AtomicReference<byte[]>();
        try (var control = new ServerSocket(0, 1, loopback);
             var data = new ServerSocket(0, 1, loopback);
             var worker = Executors.newSingleThreadExecutor()) {
            data.setSoTimeout(5000);
            control.setSoTimeout(5000);
            var server = worker.submit(() -> {
                try (var socket = control.accept();
                     var out = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
                     var in = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
                    socket.setSoTimeout(5000);
                    int port = data.getLocalPort();
                    out.print("220 FTP\r\n");
                    out.flush();
                    String current = "/";
                    for (String line; (line = in.readLine()) != null; ) {
                        String reply = switch (line) {
                            case "USER test" -> "331 Password";
                            case "PASS test" -> "230 Welcome";
                            case "TYPE I" -> "200 Binary";
                            case "FEAT" -> "211-Features\r\n MLST type*;size*;\r\n211 End";
                            case "PWD" -> "257 \"" + current + "\"";
                            case "CWD /sub" -> { current = "/sub"; yield "250 Changed"; }
                            case "PASV" -> "227 Entering Passive Mode (127,0,0,1," + port / 256 + "," + port % 256 + ")";
                            case "MLSD", "RETR /sub/data.bin", "STOR /sub/data.bin" -> {
                                out.print("150 Opening data connection\r\n");
                                out.flush();
                                try (var transfer = data.accept()) {
                                    transfer.setSoTimeout(5000);
                                    if (line.equals("MLSD")) {
                                        String listing = current.equals("/") ? "type=dir; sub\r\n" : "type=file;size=7; data.bin\r\n";
                                        transfer.getOutputStream().write(listing.getBytes(StandardCharsets.UTF_8));
                                    } else if (line.startsWith("STOR")) uploaded.set(transfer.getInputStream().readAllBytes());
                                    else transfer.getOutputStream().write(uploaded.get());
                                }
                                yield "226 Done";
                            }
                            default -> "500 Unsupported";
                        };
                        out.print(reply + "\r\n");
                        out.flush();
                    }
                }
                return null;
            });
            var endpoint = new ConnectionEndpoint("ftp", "127.0.0.1", control.getLocalPort(), "test");
            try (var ftp = new FtpFiles()) {
                ftp.connect(endpoint, "test", "test".toCharArray());
                assertEquals("sub", ftp.list(null).entries().getFirst().name());
                assertEquals("data.bin", ftp.list("/sub").entries().getFirst().name());
                assertThrows(IOException.class, () -> ftp.list("/sub\r\nPASS invalid"));
                ftp.upload("/sub", Files.write(root.resolve("data.bin"), CONTENT));
                ftp.download("/sub/data.bin", root.resolve("output"), false);
                assertArrayEquals(CONTENT, Files.readAllBytes(root.resolve("output")));
            }
            server.get(5, TimeUnit.SECONDS);
            assertArrayEquals(CONTENT, uploaded.get());
        }
    }

    @Test void s3ListsBucketsAndPaginatedPrefixesAndTransfersWithSignedSdkRequests() throws Exception {
        try (var ignored = S3Files.connect("us-east-1", "test", "secret".toCharArray(), "token".toCharArray())) {
            // Building the real production client does not require an AWS profile or perform requests.
        }
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var uploaded = new AtomicReference<byte[]>();
        var signed = new AtomicBoolean(true);
        http.createContext("/", exchange -> {
            if (!exchange.getRequestHeaders().getFirst("Authorization").startsWith("AWS4-HMAC-SHA256")) signed.set(false);
            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getQuery();
            if (path.equals("/")) {
                reply(exchange, "<ListAllMyBucketsResult><Buckets><Bucket><Name>test-files</Name></Bucket></Buckets></ListAllMyBucketsResult>");
            } else if (path.equals("/test-files") || path.equals("/test-files/")) {
                if (!query.contains("prefix=sub/")) throw new IOException();
                if (query.contains("continuation-token=next")) {
                    reply(exchange, "<ListBucketResult><IsTruncated>false</IsTruncated>"
                            + "<Contents><Key>sub/data.bin</Key><Size>7</Size></Contents></ListBucketResult>");
                } else {
                    reply(exchange, "<ListBucketResult><IsTruncated>true</IsTruncated><NextContinuationToken>next</NextContinuationToken>"
                            + "<CommonPrefixes><Prefix>sub/child/</Prefix></CommonPrefixes></ListBucketResult>");
                }
            } else if (path.equals("/test-files/sub/data.bin") && exchange.getRequestMethod().equals("PUT")) {
                uploaded.set(exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, -1);
            } else if (path.equals("/test-files/sub/data.bin")) {
                exchange.sendResponseHeaders(200, uploaded.get().length);
                exchange.getResponseBody().write(uploaded.get());
            } else exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        http.start();
        try (var s3 = new S3Files(S3Client.builder().region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "secret")))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .endpointOverride(URI.create("http://127.0.0.1:" + http.getAddress().getPort()))
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .serviceConfiguration(config -> config.chunkedEncodingEnabled(false).pathStyleAccessEnabled(true)).build())) {
            assertEquals("test-files", s3.list("s3://").entries().getFirst().name());
            var page = s3.list("s3://test-files/sub");
            assertEquals("s3://test-files/", page.parent());
            assertEquals("child", page.entries().getFirst().name());
            assertEquals("data.bin", page.entries().getLast().name());
            s3.upload(page.path(), Files.write(root.resolve("data.bin"), CONTENT));
            assertArrayEquals(CONTENT, uploaded.get());
            s3.download(s3.child(page.path(), "data.bin"), root.resolve("output"), false);
            assertArrayEquals(CONTENT, Files.readAllBytes(root.resolve("output")));
            assertTrue(signed.get());
        } finally {
            http.stop(0);
        }
    }

    private static void reply(HttpExchange exchange, String xml) throws IOException {
        var body = xml.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/xml");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }
}
