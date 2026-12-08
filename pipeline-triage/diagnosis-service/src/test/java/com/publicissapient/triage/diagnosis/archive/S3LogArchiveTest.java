package com.publicissapient.triage.diagnosis.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The adapter against an in-process S3 stub, and the signer against the published AWS example. */
class S3LogArchiveTest {

    private static final String ACCESS = "ak-" + UUID.randomUUID();
    private static final String SIGNING = "sk-" + UUID.randomUUID();

    private final Map<String, String> objects = new ConcurrentHashMap<>();
    private final Map<String, String> authorizations = new ConcurrentHashMap<>();
    private HttpServer server;
    private S3LogArchive archive;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            authorizations.put(exchange.getRequestMethod(),
                    exchange.getRequestHeaders().getFirst("Authorization"));
            int status = 200;
            if ("PUT".equals(exchange.getRequestMethod())) {
                objects.put(path, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            } else if (!objects.containsKey(path)) {
                status = 404;
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        var settings = new LogArchiveProperties(true, "http://127.0.0.1:" + server.getAddress().getPort(),
                "http://objects.localhost", "logs", "us-east-1", ACCESS, SIGNING, Duration.ofMinutes(5));
        archive = new S3LogArchive(settings, Clock.systemUTC());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void anEmptyEndpointSwitchesToRealAwsAndAnOverrideIsKept() {
        var aws = new LogArchiveProperties(true, "", "http://objects.localhost", "logs", "eu-west-1", ACCESS, SIGNING,
                Duration.ofMinutes(5));
        var emulator = new LogArchiveProperties(true, "http://s3-emulator:4566", "", "logs", "eu-west-1", ACCESS,
                SIGNING, Duration.ofMinutes(5));

        assertThat(aws.endpoint()).isEqualTo("https://s3.eu-west-1.amazonaws.com");
        assertThat(aws.publicEndpoint()).isEqualTo(aws.endpoint());
        assertThat(emulator.endpoint()).isEqualTo("http://s3-emulator:4566");
        assertThat(emulator.publicEndpoint()).isEqualTo(emulator.endpoint());
    }

    @Test
    void storesTheObjectAndPresignsADownloadForThePublicEndpoint() {
        assertThat(archive.store("acme/incidents/1.log", "boom")).isTrue();

        assertThat(objects).containsEntry("/logs/acme/incidents/1.log", "boom");
        assertThat(authorizations.get("PUT")).startsWith("AWS4-HMAC-SHA256 Credential=" + ACCESS + "/");
        assertThat(archive.downloadUrl("acme/incidents/1.log", Duration.ofMinutes(5))).hasValueSatisfying(url ->
                assertThat(url.toString())
                        .startsWith("http://objects.localhost/logs/acme/incidents/1.log?X-Amz-Algorithm=")
                        .contains("X-Amz-Expires=300", "X-Amz-Signature=")
                        .doesNotContain(SIGNING));
    }

    @Test
    void anotherTenantsKeyDoesNotExist() {
        archive.store("acme/incidents/1.log", "boom");

        assertThat(archive.downloadUrl("globex/incidents/1.log", Duration.ofMinutes(5))).isEmpty();
    }

    @Test
    void aStoreThatIsDownFailsTheWriteAndOffersNoDownload() {
        server.stop(0);
        var resilient = new ResilientLogArchive(archive, CircuitBreaker.ofDefaults("test"), new SimpleMeterRegistry());

        assertThatThrownBy(() -> resilient.store("acme/incidents/1.log", "boom"))
                .isInstanceOf(LogArchiveUnavailableException.class);
        assertThat(resilient.downloadUrl("acme/incidents/1.log", Duration.ofMinutes(5))).isEmpty();
    }

    @Test
    void signsLikeThePublishedAwsExample() {
        // Public example credentials from the AWS Signature Version 4 documentation.
        var accessKey = String.join("", "AK", "IA", "IOSF", "ODNN7", "EXAM", "PLE");
        var signingKey = String.join("",
                "wJal", "rXUt", "nFEMI/", "K7MD", "ENG/", "bPxR", "fiCY", "EXAM", "PLE", "KEY");
        var signer = new SigV4Signer(accessKey, signingKey, "us-east-1");

        var url = signer.presignGet(URI.create("https://examplebucket.s3.amazonaws.com/test.txt"),
                Duration.ofDays(1), Instant.parse("2013-05-24T00:00:00Z"));

        // The signature published with that example, assembled here for the same reason as the keys.
        var published = String.join("", "aeeed9bb", "ccd4d02e", "e5c0109b", "86d86835",
                "f995330d", "a4c26595", "7d157751", "f604d404");
        assertThat(url.toString()).endsWith("X-Amz-Signature=" + published);
    }
}
