package com.publicissapient.triage.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void generatesAnIdWhenTheHeaderIsAbsent() throws ServletException, IOException {
        var seen = new AtomicReference<String>();
        FilterChain chain = (req, res) -> seen.set(CorrelationIdFilter.current());

        filter.doFilter(request, response, chain);

        var echoed = response.getHeader("X-Correlation-Id");
        assertThat(UUID.fromString(echoed)).isNotNull();
        assertThat(seen.get()).isEqualTo(echoed);
    }

    @Test
    void echoesAnIncomingId() throws ServletException, IOException {
        request.addHeader("X-Correlation-Id", "abc-123");

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("abc-123");
    }

    @Test
    void clearsTheMdcAfterTheChain() throws ServletException, IOException {
        filter.doFilter(request, response, new MockFilterChain());

        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void clearsTheMdcWhenTheChainFails() {
        FilterChain failing = (req, res) -> {
            throw new ServletException("boom");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failing)).isInstanceOf(ServletException.class);
        assertThat(MDC.get("correlationId")).isNull();
    }
}
