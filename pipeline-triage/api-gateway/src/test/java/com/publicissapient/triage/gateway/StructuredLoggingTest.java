package com.publicissapient.triage.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.gateway.filter.CorrelationIdGlobalFilter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

/** The console log line of api-gateway, encoded with the format and service name from its own application.yml. */
class StructuredLoggingTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Test
    void aLogLineIsJsonWithTimestampLevelServiceCorrelationAndTraceIds() throws Exception {
        var environment = new StandardEnvironment();
        new YamlPropertySourceLoader()
                .load("main", new FileSystemResource("src/main/resources/application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        var context = (LoggerContext) LoggerFactory.getILoggerFactory();
        var previous = context.getObject(Environment.class.getName());
        context.putObject(Environment.class.getName(), environment);
        var encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat(environment.getRequiredProperty("logging.structured.format.console"));
        encoder.setCharset(StandardCharsets.UTF_8);
        encoder.start();
        List<String> lines = new ArrayList<>();
        // Encodes while the event is appended, so the line holds the logging context of that moment.
        var appender = new AppenderBase<ILoggingEvent>() {
            @Override
            protected void append(ILoggingEvent event) {
                lines.add(new String(encoder.encode(event), StandardCharsets.UTF_8).strip());
            }
        };
        appender.setContext(context);
        appender.start();
        Logger logger = context.getLogger(CorrelationIdGlobalFilter.class.getName());
        var level = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.INFO);
        logger.addAppender(appender);
        var correlationId = UUID.randomUUID().toString();
        try {
            // Micrometer Tracing puts this key into the logging context while a span is active.
            MDC.put("traceId", TRACE_ID);
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/incidents")
                    .header(CorrelationIdGlobalFilter.HEADER, correlationId));
            new CorrelationIdGlobalFilter().filter(exchange, forwarded -> Mono.empty()).block();
        } finally {
            MDC.clear();
            logger.detachAppender(appender);
            logger.setLevel(level);
            encoder.stop();
            if (previous == null) {
                context.removeObject(Environment.class.getName());
            } else {
                context.putObject(Environment.class.getName(), previous);
            }
        }

        assertThat(lines).hasSize(1);
        System.out.println("SAMPLE-LOG " + lines.get(0));
        var json = new ObjectMapper().readTree(lines.get(0));
        assertThat(json.path("@timestamp").asText()).isNotBlank();
        assertThat(json.at("/log/level").asText()).isEqualTo("INFO");
        assertThat(json.at("/service/name").asText()).isEqualTo("api-gateway");
        assertThat(json.path("correlationId").asText()).isEqualTo(correlationId);
        assertThat(json.path("traceId").asText()).isEqualTo(TRACE_ID);
    }
}
