package com.publicissapient.triage.gateway.filter;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Ensures every request carries an {@code X-Correlation-Id} (downstream and in the response) and
 * strips client-supplied {@code X-Internal-*} headers so they cannot be spoofed.
 */
@Component
public class CorrelationIdGlobalFilter implements GlobalFilter, Ordered {

    public static final String HEADER = "X-Correlation-Id";
    private static final String INTERNAL_PREFIX = "x-internal-";
    private static final Logger log = LoggerFactory.getLogger(CorrelationIdGlobalFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(HEADER);
        String correlationId = (incoming == null || incoming.isBlank()) ? UUID.randomUUID().toString() : incoming;

        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(h -> {
                    List<String> internal = h.keySet().stream()
                            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(INTERNAL_PREFIX))
                            .toList();
                    if (!internal.isEmpty()) {
                        log.debug("Stripping internal headers {}", internal);
                        internal.forEach(h::remove);
                    }
                    h.set(HEADER, correlationId);
                })
                .build();

        exchange.getResponse().getHeaders().set(HEADER, correlationId);
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, correlationId);
            return Mono.empty();
        });
        return chain.filter(exchange.mutate().request(request).build())
                .doFinally(signal -> logAccess(exchange, correlationId));
    }

    /** One line per proxied request. The id is bound only while it is written: reactive threads are shared. */
    private static void logAccess(ServerWebExchange exchange, String correlationId) {
        try (var ignored = MDC.putCloseable("correlationId", correlationId)) {
            log.info("gateway request method={} path={} status={}", exchange.getRequest().getMethod(),
                    exchange.getRequest().getPath().value(), exchange.getResponse().getStatusCode());
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
