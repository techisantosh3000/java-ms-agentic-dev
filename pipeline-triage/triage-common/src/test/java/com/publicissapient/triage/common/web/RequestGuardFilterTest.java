package com.publicissapient.triage.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

class RequestGuardFilterTest {

    private static final int LIMIT = 100;

    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    private final RequestGuardFilter filter = new RequestGuardFilter(json, LIMIT);
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockFilterChain chain = new MockFilterChain();

    @ParameterizedTest
    @CsvSource({
        "100, application/json,                 200",
        "101, application/json,                 413",
        "10,  application/problem+json,         200",
        "10,  application/json;charset=UTF-8,   200",
        "10,  text/plain,                       415",
        "10,  application/xml,                  415",
        "10,  not a type,                       415",
        "10,  ,                                 415",
        "0,   ,                                 200"
    })
    void guardsSizeAndContentType(int size, String contentType, int expected) throws Exception {
        filter.doFilter(request(size, contentType), response, chain);

        assertThat(response.getStatus()).isEqualTo(expected);
        assertThat(chain.getRequest() != null).isEqualTo(expected == 200);
        if (expected != 200) {
            assertThat(response.getContentType()).startsWith("application/problem+json");
        }
    }

    @Test
    void aChunkedBodyWithoutContentLengthIsBoundedToo() throws Exception {
        var chunked = new MockHttpServletRequest("POST", "/api/v1/webhooks/airflow") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        chunked.setContentType("application/json");
        chunked.setContent("x".repeat(LIMIT + 1).getBytes(StandardCharsets.UTF_8));

        filter.doFilter(chunked, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void theNextReaderGetsTheSameBytes() throws Exception {
        filter.doFilter(request(10, "application/json"), response, chain);

        assertThat(chain.getRequest().getInputStream().readAllBytes()).hasSize(10);
    }

    private static MockHttpServletRequest request(int size, String contentType) {
        var request = new MockHttpServletRequest("POST", "/api/v1/webhooks/airflow");
        if (contentType != null) {
            request.setContentType(contentType);
        }
        request.setContent("x".repeat(size).getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
