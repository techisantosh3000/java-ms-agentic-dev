package com.publicissapient.triage.gateway.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.encoder.EncoderBase;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.TimeBasedRollingPolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;

/**
 * Copy of the triage-common class (the gateway does not depend on that module).
 * Routes the {@code AUDIT} logger to its own rolling JSON-lines file and nowhere else (additivity off). The file is
 * opened for appending with mode 640. See docs/AUDIT.md.
 */
public final class AuditLogSink {

    static final String APPENDER = "AUDIT_FILE";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern TOKEN = Pattern.compile(
            "(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+|\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private static final Pattern NAMED = Pattern.compile(
            "(?i)((?:password|passwd|secret|token|api[_-]?key|credential)[\\w-]*[=:/])[^\\s&;,/]+");

    private AuditLogSink() {
    }

    /** @return {@code false} when the file cannot be opened; the logger is then left as it was */
    public static boolean install(Path directory, int retentionDays) {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
            return false;
        }
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            return false;
        }
        var base = directory.toString().replace('\\', '/');
        var encoder = new JsonLines();
        encoder.setContext(context);
        encoder.start();
        var appender = new RestrictedAppender();
        appender.setContext(context);
        appender.setName(APPENDER);
        appender.setEncoder(encoder);
        appender.setAppend(true);
        appender.setFile(base + "/audit.jsonl");
        var policy = new TimeBasedRollingPolicy<ILoggingEvent>();
        policy.setContext(context);
        policy.setParent(appender);
        policy.setFileNamePattern(base + "/audit.%d{yyyy-MM-dd}.jsonl");
        policy.setMaxHistory(retentionDays);
        policy.setCleanHistoryOnStart(true);
        policy.start();
        appender.setRollingPolicy(policy);

        var audit = context.getLogger("AUDIT");
        remove(audit);
        appender.start();
        if (!appender.isStarted()) {
            policy.stop();
            return false;
        }
        audit.addAppender(appender);
        audit.setLevel(Level.INFO);
        audit.setAdditive(false);
        return true;
    }

    private static void remove(Logger audit) {
        var previous = audit.getAppender(APPENDER);
        if (previous != null) {
            audit.detachAppender(previous);
            previous.stop();
        }
    }

    /** One JSON object for an audit message, with the documented field names and every value redacted. */
    static String line(Instant timestamp, String message) {
        var out = new LinkedHashMap<String, String>();
        out.put("timestamp", timestamp.toString());
        try {
            Map<?, ?> in = JSON.readValue(message, Map.class);
            copy(in, "event", out, "action");
            copy(in, "actor", out, "actor");
            copy(in, "role", out, "role");
            copy(in, "tenant", out, "tenant");
            copy(in, "resource", out, "target");
            copy(in, "outcome", out, "outcome");
            copy(in, "correlationId", out, "requestId");
        } catch (JsonProcessingException e) {
            out.put("message", redact(message));
        }
        try {
            return JSON.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise an audit entry", e);
        }
    }

    private static void copy(Map<?, ?> in, String from, Map<String, String> out, String to) {
        var value = in.get(from);
        out.put(to, value == null ? "none" : redact(value.toString()));
    }

    static String redact(String value) {
        return NAMED.matcher(TOKEN.matcher(value).replaceAll("[REDACTED]")).replaceAll("$1[REDACTED]");
    }

    private static final class JsonLines extends EncoderBase<ILoggingEvent> {
        @Override
        public byte[] headerBytes() {
            return null;
        }

        @Override
        public byte[] encode(ILoggingEvent event) {
            return (line(event.getInstant(), event.getFormattedMessage()) + "\n").getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public byte[] footerBytes() {
            return null;
        }
    }

    /** Sets mode 640 on every file it opens, including the one created by a rollover. */
    private static final class RestrictedAppender extends RollingFileAppender<ILoggingEvent> {
        @Override
        public void openFile(String name) throws IOException {
            super.openFile(name);
            var file = Path.of(name);
            if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
            }
        }
    }
}
