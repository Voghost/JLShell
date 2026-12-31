package com.jlshell.connectionpack.files;

import com.jlshell.plugin.api.connection.ConnectionEndpoint;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPReply;

final class FtpFiles implements FileSession {
    private final FTPClient ftp = new FTPClient();

    void connect(ConnectionEndpoint endpoint, String user, char[] password) throws IOException {
        if (user.isBlank() || user.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
        for (char c : password) if (c == '\r' || c == '\n') throw new IllegalArgumentException();
        ftp.setConnectTimeout(12_000);
        ftp.setDefaultTimeout(30_000);
        ftp.setDataTimeout(Duration.ofSeconds(30));
        ftp.setControlEncoding("UTF-8");
        ftp.setIpAddressFromPasvResponse(false);
        ftp.connect(endpoint.target(), endpoint.port());
        if (!FTPReply.isPositiveCompletion(ftp.getReplyCode()) || !ftp.login(user, new String(password))) {
            throw new IOException();
        }
        ftp.enterLocalPassiveMode();
        if (!ftp.setFileType(FTP.BINARY_FILE_TYPE)) throw new IOException();
    }

    private static String checked(String path) throws IOException {
        if (path == null || !path.startsWith("/") || path.chars().anyMatch(Character::isISOControl)) {
            throw new IOException();
        }
        return path;
    }

    @Override public Directory list(String directory) throws IOException {
        if (directory != null && !ftp.changeWorkingDirectory(checked(directory))) throw new IOException();
        String path = checked(ftp.printWorkingDirectory());
        var items = new ArrayList<Entry>();
        var listing = ftp.hasFeature("MLST") ? ftp.mlistDir() : ftp.listFiles();
        if (!FTPReply.isPositiveCompletion(ftp.getReplyCode())) throw new IOException();
        for (var file : listing) {
            if (file.isDirectory() || file.isFile()) {
                items.add(new Entry(file.getName(), file.isDirectory(), file.getSize(),
                        file.getTimestamp() == null ? null : file.getTimestampInstant()));
            }
        }
        return new Directory(path, parentPath(path), items, null);
    }

    private static String parentPath(String path) {
        return FileSession.parent(path.endsWith("/") && path.length() > 1 ? path.substring(0, path.length() - 1) : path);
    }

    @Override public void read(String path, OutputStream output) throws IOException {
        if (!ftp.retrieveFile(checked(path), output)) throw new IOException();
    }

    @Override public void upload(String directory, Path source) throws IOException {
        try (var input = Files.newInputStream(source)) {
            if (!ftp.storeFile(checked(child(directory, source.getFileName().toString())), input)) throw new IOException();
        }
    }

    @Override public void close() throws IOException {
        ftp.disconnect();
    }
}
