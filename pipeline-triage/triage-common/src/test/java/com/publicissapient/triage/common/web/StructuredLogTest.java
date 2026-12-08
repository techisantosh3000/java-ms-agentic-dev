package com.publicissapient.triage.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.security.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;

/** The console format of every service ({@code logging.structured.format.console=ecs}). */
class StructuredLogTest {

    @AfterEach
    void clear() {
        MDC.clear();
        TenantContext.clear();
    }

    @Test
    void aLogLineIsJsonWithCorrelationTraceAndTenantIds() throws Exception {
        var context = (LoggerContext) LoggerFactory.getILoggerFactory();
        var previous = context.getObject(Environment.class.getName());
        context.putObject(Environment.class.getName(), new MockEnvironment());
        var encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat("ecs");
        encoder.setCharset(StandardCharsets.UTF_8);
        encoder.start();
        try {
            MDC.put("correlationId", "corr-1");
            // Put there by Micrometer Tracing while a span is active.
            MDC.put("traceId", UUID.randomUUID().toString().replace("-", ""));
            TenantContext.set("acme");
            Logger logger = context.getLogger("test");
            var event = new LoggingEvent(Logger.FQCN, logger, Level.INFO, "line with \"quotes\"\nand a break",
                    null, null);

            var line = new String(encoder.encode(event), StandardCharsets.UTF_8);

            assertThat(line.strip()).doesNotContain("\n");
            var json = new ObjectMapper().readTree(line);
            assertThat(json.path("message").asText()).startsWith("line with");
            assertThat(json.path("correlationId").asText()).isEqualTo("corr-1");
            assertThat(json.path("traceId").asText()).hasSize(32);
            assertThat(json.path("tenantId").asText()).isEqualTo("acme");
        } finally {
            encoder.stop();
            if (previous == null) {
                context.removeObject(Environment.class.getName());
            } else {
                context.putObject(Environment.class.getName(), previous);
            }
        }
    }
}
