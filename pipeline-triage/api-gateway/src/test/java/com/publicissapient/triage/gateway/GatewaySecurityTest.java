package com.publicissapient.triage.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

/**
 * Boots the gateway on a random port with all routes pointing at WireMock. The JWT decoder is mocked,
 * so a bearer token is accepted without contacting the identity provider.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.data.redis.repositories.enabled=false"})
@ActiveProfiles("test")
// Tests switch metrics export off by default; without it there is no Prometheus endpoint to check.
@AutoConfigureObservability(tracing = false)
// The first proxied request pays the cold-start cost, which can exceed the 5 s default on a loaded machine.
@AutoConfigureWebTestClient(timeout = "PT30S")
class GatewaySecurityTest {

    private static final String TOKEN = java.util.UUID.randomUUID().toString();

    private static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());

    // Absolute: this client is bound to the application context, and CORS needs the request's scheme and host.
    private static final String PREFLIGHT_URL = "http://localhost:8080/api/v1/incidents";

    static {
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + WIREMOCK.port();
        registry.add("INGESTION_URL", () -> base);
        registry.add("INCIDENT_URL", () -> base);
        registry.add("DIAGNOSIS_URL", () -> base);
        registry.add("REMEDIATION_URL", () -> base);
    }

    @AfterAll
    static void stop() {
        WIREMOCK.stop();
    }

    @Autowired
    private WebTestClient webTestClient;

    @MockitoBean
    private ReactiveJwtDecoder jwtDecoder;

    @MockitoBean
    private RedisRateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        allow(true);
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v1/incidents"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[]")));
        Jwt jwt = Jwt.withTokenValue(java.util.UUID.randomUUID().toString())
                .header("alg", "none")
                .subject("alice")
                .claim("preferred_username", "alice")
                .claim("realm_access", Map.of("roles", List.of("VIEWER")))
                .claim("tenant_id", "acme")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        given(jwtDecoder.decode(anyString())).willReturn(Mono.just(jwt));
    }

    @Test
    void rejectsRequestWithoutToken() {
        webTestClient.get().uri("/api/v1/incidents")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void proxiesAuthenticatedRequestWithCorrelationId() {
        webTestClient.get().uri("/api/v1/incidents")
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-Internal-Secret", java.util.UUID.randomUUID().toString())
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists("X-Correlation-Id")
                .expectBody().json("[]");

        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/api/v1/incidents"))
                .withHeader("X-Correlation-Id", matching(".+"))
                .withoutHeader("X-Internal-Secret"));
    }

    @Test
    void preflightFromExplorerOriginSucceedsWithoutToken() {
        webTestClient.options().uri(PREFLIGHT_URL)
                .header("Origin", "http://localhost:8088")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type, X-Correlation-Id")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:8088")
                .expectHeader().valueEquals("Access-Control-Max-Age", "3600")
                .expectHeader().doesNotExist("Access-Control-Allow-Credentials");
    }

    @Test
    void preflightFromOtherOriginIsNotAllowed() {
        webTestClient.options().uri(PREFLIGHT_URL)
                .header("Origin", "http://evil.example.com")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }

    @Test
    void prometheusIsReachableWithoutToken() {
        webTestClient.get().uri("/actuator/prometheus")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void rateLimitsEachClient() {
        allow(false);

        webTestClient.get().uri("/api/v1/incidents")
                .header("Authorization", "Bearer " + TOKEN)
                .exchange()
                .expectStatus().isEqualTo(429);

        verify(rateLimiter).isAllowed("incidents", "alice");
    }

    @Test
    void rejectsOversizedRequestBody() {
        webTestClient.post().uri("/api/v1/incidents/1/resolve")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("x".repeat(300_000))
                .exchange()
                .expectStatus().isEqualTo(413)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(413);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/nope", "/api/v2/incidents", "/api/v1/unknown", "/api/v1/incidents/%2e%2e/secret"})
    void unknownPathsAreProblemsWithoutInternals(String path) {
        var body = webTestClient.get().uri(URI.create(path))
                .header("Authorization", "Bearer " + TOKEN)
                .exchange()
                .expectStatus().is4xxClientError()
                .expectBody(String.class).returnResult().getResponseBody();

        assertThat(String.valueOf(body)).doesNotContain("Exception", "at org.", "at com.", "trace");
    }

    @Test
    void anUnknownPathIsA404Problem() {
        webTestClient.get().uri("/nope")
                .header("Authorization", "Bearer " + TOKEN)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void duplicatedAndUnexpectedHeadersDoNotBreakTheRequest() {
        webTestClient.get().uri("/api/v1/incidents")
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-Correlation-Id", "first", "second")
                .header("X-Unexpected", "a", "b")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void sendsSecurityHeaders() {
        webTestClient.get().uri("https://localhost:8080/api/v1/incidents")
                .exchange()
                .expectHeader().valueEquals("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains")
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().valueEquals("Content-Security-Policy",
                        "default-src 'none'; frame-ancestors 'none'");
    }

    @Test
    void otherActuatorEndpointsAreDenied() {
        webTestClient.get().uri("/actuator/env")
                .header("Authorization", "Bearer " + TOKEN)
                .exchange()
                .expectStatus().isForbidden();
    }

    private void allow(boolean allowed) {
        given(rateLimiter.isAllowed(anyString(), anyString()))
                .willReturn(Mono.just(new RateLimiter.Response(allowed, Map.of())));
    }

    @Test
    void auditsAuthenticationAndDeniedAccessWithoutTheToken() {
        var logger = (Logger) LoggerFactory.getLogger("AUDIT");
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            webTestClient.get().uri("/api/v1/incidents")
                    .exchange()
                    .expectStatus().isUnauthorized();
            webTestClient.get().uri("/actuator/env")
                    .header("Authorization", "Bearer " + TOKEN)
                    .header("X-Correlation-Id", "corr-1")
                    .exchange()
                    .expectStatus().isForbidden();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                .anySatisfy(line -> assertThat(line).contains(
                        "\"event\":\"authentication\"", "\"actor\":\"anonymous\"", "\"outcome\":\"failure\""))
                .anySatisfy(line -> assertThat(line).contains(
                        "\"event\":\"authentication\"", "\"actor\":\"alice\"", "\"outcome\":\"success\""))
                .anySatisfy(line -> assertThat(line).contains(
                        "\"event\":\"access.denied\"", "\"actor\":\"alice\"", "\"role\":\"ROLE_VIEWER\"",
                        "\"tenant\":\"acme\"", "\"resource\":\"GET /actuator/env\"", "\"correlationId\":\"corr-1\""))
                .allSatisfy(line -> assertThat(line).doesNotContain(TOKEN));
    }

    @Test
    void healthIsPublic() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().value(status -> org.assertj.core.api.Assertions.assertThat(status).isNotEqualTo(401));
    }
}
