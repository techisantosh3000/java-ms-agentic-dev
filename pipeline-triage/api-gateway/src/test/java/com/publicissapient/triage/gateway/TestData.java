package com.publicissapient.triage.gateway;

import java.util.UUID;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

/** Test data builders of api-gateway. */
public final class TestData {

    private TestData() {
    }

    /** A request carrying one header with a random value. */
    public static MockServerWebExchange exchangeWithHeader(String name) {
        return MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/incidents").header(name, UUID.randomUUID().toString()));
    }
}
