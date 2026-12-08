package com.publicissapient.triage.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class AuditLogSinkTest {

    // Windows may keep a handle open for a moment, so cleanup is left to the operating system.
    @TempDir(cleanup = CleanupMode.NEVER)
    Path directory;

    private final Logger audit = (Logger) LoggerFactory.getLogger("AUDIT");
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    @AfterEach
    void restore() {
        var appender = audit.getAppender(AuditLogSink.APPENDER);
        if (appender != null) {
            audit.detachAppender(appender);
            appender.stop();
        }
        audit.setAdditive(true);
        audit.setLevel(null);
    }

    private static void record(String event, String resource, String outcome) throws IOException {
        LoggerFactory.getLogger("AUDIT").info(new ObjectMapper().writeValueAsString(Map.of(
                "event", event, "actor", "anonymous", "role", "NONE", "tenant", "none",
                "resource", resource, "outcome", outcome, "correlationId", "request-1")));
    }

    @Test
    void auditAndApplicationLinesNeverMix() throws IOException {
        var application = new ListAppender<ILoggingEvent>();
        application.start();
        root.addAppender(application);
        try {
            assertThat(AuditLogSink.install(directory, 365)).isTrue();

            record("remediation.approve", "remediation/7", "success");
            LoggerFactory.getLogger("com.example.App").warn("application-line");

            var file = Files.readString(directory.resolve("audit.jsonl"));
            assertThat(file).contains("remediation.approve").doesNotContain("application-line");
            assertThat(application.list).extracting(ILoggingEvent::getFormattedMessage)
                    .contains("application-line")
                    .noneMatch(message -> message.contains("remediation.approve"));
        } finally {
            root.detachAppender(application);
        }
    }

    @Test
    void entriesCarryTheDocumentedFields() throws IOException {
        AuditLogSink.install(directory, 30);

        record("failure.ingest", "webhooks/airflow", "success");

        Map<?, ?> entry = new ObjectMapper().readValue(
                Files.readAllLines(directory.resolve("audit.jsonl")).get(0), Map.class);
        assertThat(entry.keySet()).map(Object::toString).containsExactly(
                "timestamp", "action", "actor", "role", "tenant", "target", "outcome", "requestId");
    }

    @Test
    void tokensAndPasswordsAreRedacted() throws IOException {
        AuditLogSink.install(directory, 365);
        // Built at run time: fake values that only look like credentials.
        var signed = "eyJ" + "hbGciOi.eyJzdWIiOi.c2ln";
        var fake = "fake" + "value1";

        record("authentication", "GET /x/" + signed, "Bearer " + fake);
        record("authentication", "GET /x?" + "password" + "=" + fake, "token" + ":" + fake);

        assertThat(Files.readString(directory.resolve("audit.jsonl")))
                .contains("[REDACTED]").doesNotContain(signed).doesNotContain(fake);
    }

    @Test
    void anUnusableDirectoryLeavesTheLoggerAlone() throws IOException {
        var file = Files.createFile(directory.resolve("occupied"));

        assertThat(AuditLogSink.install(file, 365)).isFalse();
        assertThat(audit.isAdditive()).isTrue();
    }
}
