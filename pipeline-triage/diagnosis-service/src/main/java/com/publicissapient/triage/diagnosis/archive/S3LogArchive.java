package com.publicissapient.triage.diagnosis.archive;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/** {@link LogArchive} over the S3 HTTP API with path-style addressing. Failures are thrown. */
public final class S3LogArchive implements LogArchive {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(TIMEOUT).build();
    private final LogArchiveProperties settings;
    private final SigV4Signer signer;
    private final Clock clock;

    public S3LogArchive(LogArchiveProperties settings, Clock clock) {
        this.settings = settings;
        this.signer = new SigV4Signer(settings.accessKey(), settings.secretKey(), settings.region());
        this.clock = clock;
    }

    @Override
    public boolean store(String key, String content) {
        var status = send("PUT", key, content.getBytes(StandardCharsets.UTF_8));
        if (status / 100 != 2) {
            throw new IllegalStateException("Object store PUT returned " + status);
        }
        return true;
    }

    @Override
    public Optional<URI> downloadUrl(String key, Duration ttl) {
        var status = send("HEAD", key, new byte[0]);
        if (status == 404) {
            return Optional.empty();
        }
        if (status / 100 != 2) {
            throw new IllegalStateException("Object store HEAD returned " + status);
        }
        // Signed for the address the caller can reach, which may differ from the in-cluster one.
        return Optional.of(signer.presignGet(object(settings.publicEndpoint(), key), ttl, clock.instant()));
    }

    private int send(String method, String key, byte[] body) {
        var uri = object(settings.endpoint(), key);
        var request = HttpRequest.newBuilder(uri).timeout(TIMEOUT)
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        signer.headers(method, uri, body, clock.instant()).forEach(request::header);
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling the object store", e);
        }
    }

    private URI object(String endpoint, String key) {
        return URI.create(endpoint.replaceAll("/+$", "") + "/" + settings.bucket() + "/" + key);
    }
}
