package com.publicissapient.triage.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.gateway.TestData;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

class InternalHeaderEdgeTest {

    private final CorrelationIdGlobalFilter filter = new CorrelationIdGlobalFilter();

    @ParameterizedTest
    @ValueSource(strings = {"X-Internal-Secret", "x-internal-secret", "X-INTERNAL-USER", "X-Internal-"})
    void internalHeadersAreStrippedInAnyLetterCase(String header) {
        var forwarded = new AtomicReference<ServerWebExchange>();

        filter.filter(TestData.exchangeWithHeader(header), exchange -> {
            forwarded.set(exchange);
            return Mono.empty();
        }).block();

        assertThat(forwarded.get().getRequest().getHeaders().containsKey(header)).isFalse();
    }
}
