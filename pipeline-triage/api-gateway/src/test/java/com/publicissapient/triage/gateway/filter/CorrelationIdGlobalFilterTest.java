package com.publicissapient.triage.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

class CorrelationIdGlobalFilterTest {

    private final CorrelationIdGlobalFilter filter = new CorrelationIdGlobalFilter();
    private final AtomicReference<ServerWebExchange> captured = new AtomicReference<>();
    private final GatewayFilterChain chain = exchange -> {
        captured.set(exchange);
        return Mono.empty();
    };

    @Test
    void generatesIdWhenAbsent() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/incidents"));

        filter.filter(exchange, chain).block();

        String forwarded = captured.get().getRequest().getHeaders().getFirst(CorrelationIdGlobalFilter.HEADER);
        assertThat(forwarded).isNotBlank();
        assertThat(UUID.fromString(forwarded)).isNotNull();
        assertThat(exchange.getResponse().getHeaders().getFirst(CorrelationIdGlobalFilter.HEADER)).isEqualTo(forwarded);
    }

    @Test
    void preservesIdWhenPresent() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/incidents").header(CorrelationIdGlobalFilter.HEADER, "corr-123"));

        filter.filter(exchange, chain).block();

        assertThat(captured.get().getRequest().getHeaders().getFirst(CorrelationIdGlobalFilter.HEADER))
                .isEqualTo("corr-123");
        assertThat(exchange.getResponse().getHeaders().getFirst(CorrelationIdGlobalFilter.HEADER))
                .isEqualTo("corr-123");
    }

    @Test
    void stripsInternalHeaders() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/incidents")
                .header("X-Internal-Secret", java.util.UUID.randomUUID().toString())
                .header("x-internal-user", "admin")
                .header("X-Other", "keep"));

        filter.filter(exchange, chain).block();

        var headers = captured.get().getRequest().getHeaders();
        assertThat(headers.containsKey("X-Internal-Secret")).isFalse();
        assertThat(headers.containsKey("x-internal-user")).isFalse();
        assertThat(headers.getFirst("X-Other")).isEqualTo("keep");
    }

    @Test
    void runsWithHighestPrecedence() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }
}
