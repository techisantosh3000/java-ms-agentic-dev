package com.publicissapient.triage.diagnosis.archive;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Run by scripts/cloud-evidence.ps1 against a live S3 endpoint; skipped in every normal build. */
@EnabledIfEnvironmentVariable(named = "CLOUD_SMOKE_ENDPOINT", matches = "http.+")
class S3CloudSmokeTest {

    @Test
    void storesAndReadsBackOneObjectThroughTheAdapter() throws Exception {
        var env = System.getenv();
        var settings = new LogArchiveProperties(true, env.get("CLOUD_SMOKE_ENDPOINT"), null,
                env.get("CLOUD_SMOKE_BUCKET"), "us-east-1", env.get("S3_ACCESS_KEY_ID"),
                env.get("S3_SECRET_ACCESS_KEY"), Duration.ofMinutes(5));
        var archive = new S3LogArchive(settings, Clock.systemUTC());
        var key = "cloud-smoke/" + UUID.randomUUID() + ".log";
        var content = "cloud smoke " + UUID.randomUUID();

        assertThat(archive.store(key, content)).isTrue();
        var url = archive.downloadUrl(key, Duration.ofMinutes(5)).orElseThrow();
        var response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                .send(HttpRequest.newBuilder(url).GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(content);
        System.out.println("CLOUD-SMOKE-OBJECT-OK " + settings.endpoint() + "/" + settings.bucket() + "/" + key);
    }
}
