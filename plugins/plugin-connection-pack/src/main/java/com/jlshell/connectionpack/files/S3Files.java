package com.jlshell.connectionpack.files;

import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

final class S3Files implements FileSession {
    static final String ROOT = "s3://";
    private final S3Client s3;

    S3Files(S3Client client) {
        this.s3 = client;
    }

    static S3Files connect(String region, String accessKey, char[] secret, char[] token) {
        if (!region.matches("[a-z]{2}(?:-[a-z]+)+-[0-9]{1,2}")) throw new IllegalArgumentException();
        var credentials = token.length == 0 ? AwsBasicCredentials.create(accessKey, new String(secret))
                : AwsSessionCredentials.create(accessKey, new String(secret), new String(token));
        var client = S3Client.builder()
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(12)).socketTimeout(Duration.ofSeconds(45)))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofMinutes(30)))
                .crossRegionAccessEnabled(true)
                .build();
        return new S3Files(client);
    }

    private record Location(String bucket, String key) {
        static Location parse(String path) {
            if (!path.startsWith(ROOT)) throw new IllegalArgumentException();
            String[] parts = path.substring(ROOT.length()).split("/", 2);
            String bucket = parts[0];
            if (!bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]") || bucket.contains("..")
                    || bucket.matches("[0-9]+(\\.[0-9]+){3}")) throw new IllegalArgumentException();
            return new Location(bucket, parts.length == 1 ? "" : parts[1]);
        }
    }

    @Override public Directory list(String directory) {
        var entries = new ArrayList<Entry>();
        if (ROOT.equals(directory)) {
            for (var page : s3.listBucketsPaginator(request -> request.maxBuckets(1000))) {
                page.buckets().forEach(bucket -> entries.add(new Entry(bucket.name(), true, 0, bucket.creationDate())));
            }
            return new Directory(ROOT, null, entries, null);
        }
        var location = Location.parse(directory);
        String prefix = location.key().isEmpty() || location.key().endsWith("/") ? location.key() : location.key() + "/";
        String path = ROOT + location.bucket() + "/" + prefix;
        String parent = prefix.isEmpty() ? ROOT : path.substring(0, path.lastIndexOf('/', path.length() - 2) + 1);
        for (var page : s3.listObjectsV2Paginator(request -> request.bucket(location.bucket()).delimiter("/").prefix(prefix))) {
            page.commonPrefixes().forEach(folder -> {
                String name = folder.prefix().substring(prefix.length());
                if (name.endsWith("/")) entries.add(new Entry(name.substring(0, name.length() - 1), true, 0, null));
            });
            page.contents().forEach(object -> {
                String name = object.key().substring(prefix.length());
                if (!name.isEmpty()) entries.add(new Entry(name, false, object.size(), object.lastModified()));
            });
        }
        return new Directory(path, parent, entries, null);
    }

    @Override public void read(String path, OutputStream output) {
        var location = Location.parse(path);
        s3.getObject(request -> request.bucket(location.bucket()).key(location.key()), ResponseTransformer.toOutputStream(output));
    }

    @Override public void upload(String directory, Path source) {
        var location = Location.parse(child(directory, source.getFileName().toString()));
        s3.putObject(request -> request.bucket(location.bucket()).key(location.key()), source);
    }

    @Override public void close() {
        s3.close();
    }
}
