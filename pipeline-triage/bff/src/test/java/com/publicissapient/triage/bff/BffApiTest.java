package com.publicissapient.triage.bff;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.session.MapSessionRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BffApiTest {

    private static final WireMockServer GATEWAY = new WireMockServer(wireMockConfig().dynamicPort());
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String INCIDENT = "/api/v1/incidents/" + ID;
    private static final String DIAGNOSIS = "/api/v1/diagnoses/" + ID;
    private static final String REMEDIATIONS = "/api/v1/remediations";

    static {
        GATEWAY.start();
    }

    private static final TestIdentityProvider IDP = new TestIdentityProvider(GATEWAY);

    @DynamicPropertySource
    static void gateway(DynamicPropertyRegistry registry) {
        registry.add("bff.gateway-url", GATEWAY::baseUrl);
        registry.add("bff.logout-uri", () -> GATEWAY.baseUrl() + "/idp/logout");
        registry.add("spring.security.oauth2.client.provider.triage-bff.token-uri",
                () -> GATEWAY.baseUrl() + "/idp/token");
        registry.add("spring.security.oauth2.client.provider.triage-bff.jwk-set-uri",
                () -> GATEWAY.baseUrl() + "/idp/certs");
    }

    @AfterAll
    static void stop() {
        GATEWAY.stop();
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CircuitBreakerRegistry breakers;

    @Autowired
    private MapSessionRepository sessions;

    @BeforeEach
    void reset() {
        GATEWAY.resetAll();
        breakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    /** Signs in through the real code flow as a user with the one role, then adds its cookies to the request. */
    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) throws Exception {
        var browser = IDP.signIn(mvc, role);
        return request.cookie(browser.session(), browser.csrf()).header("X-XSRF-TOKEN", browser.csrf().getValue());
    }

    private static void stubHappyPath() {
        GATEWAY.stubFor(get(urlPathEqualTo(INCIDENT)).willReturn(okJson("{\"pipelineId\":\"sales\"}")));
        GATEWAY.stubFor(get(urlPathEqualTo(DIAGNOSIS)).willReturn(okJson("{\"category\":\"SCHEMA_DRIFT\"}")));
        GATEWAY.stubFor(get(urlPathEqualTo(REMEDIATIONS))
                .willReturn(okJson("[{\"status\":\"PENDING_APPROVAL\"}]")));
    }

    private org.springframework.test.web.servlet.ResultActions view() throws Exception {
        return mvc.perform(as("viewer", MockMvcRequestBuilders.get("/bff/incidents/{id}/view", ID)));
    }

    @Test
    void viewAggregatesTheThreeServicesAndRelaysTheToken() throws Exception {
        stubHappyPath();

        view().andExpect(status().isOk())
                .andExpect(jsonPath("$.incident.pipelineId").value("sales"))
                .andExpect(jsonPath("$.diagnosis.category").value("SCHEMA_DRIFT"))
                .andExpect(jsonPath("$.remediations[0].status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.degraded").value(false));

        for (var path : List.of(INCIDENT, DIAGNOSIS, REMEDIATIONS)) {
            GATEWAY.verify(getRequestedFor(urlPathEqualTo(path))
                    .withHeader("Authorization", equalTo("Bearer " + IDP.accessToken("viewer"))));
        }
        GATEWAY.verify(getRequestedFor(urlPathEqualTo(REMEDIATIONS))
                .withQueryParam("incidentId", equalTo(ID.toString())));
    }

    @Test
    void listRelaysFiltersWithAClampedPageSize() throws Exception {
        GATEWAY.stubFor(get(urlPathEqualTo("/api/v1/incidents")).willReturn(okJson("{\"content\":[]}")));

        mvc.perform(as("viewer", MockMvcRequestBuilders.get("/bff/incidents?size=500&pipelineId=a b&x=1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        GATEWAY.verify(getRequestedFor(urlPathEqualTo("/api/v1/incidents"))
                .withQueryParam("size", equalTo("100"))
                .withQueryParam("pipelineId", equalTo("a b")));
    }

    @Test
    void requestWithoutASessionIs401AndReachesNothing() throws Exception {
        for (var path : List.of("/bff/incidents", "/bff/session")) {
            mvc.perform(MockMvcRequestBuilders.get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
        // A bearer token is not a way in: the browser API accepts the session cookie only.
        mvc.perform(MockMvcRequestBuilders.get("/bff/incidents").header("Authorization", "Bearer " + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());

        assertThat(GATEWAY.getAllServeEvents()).isEmpty();
    }

    @Test
    void loginRedirectsWithPkceAndSetsAHardenedSessionCookie() throws Exception {
        var response = mvc.perform(MockMvcRequestBuilders.get("/bff/oauth2/authorization/triage-bff"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse();

        assertThat(response.getRedirectedUrl())
                .contains("/protocol/openid-connect/auth?", "response_type=code", "code_challenge_method=S256");
        assertThat(response.getHeaders("Set-Cookie"))
                .filteredOn(cookie -> cookie.startsWith("TRIAGE_SESSION="))
                .singleElement().asString()
                .contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/");
    }

    @Test
    void noResponseEverCarriesAToken() throws Exception {
        stubHappyPath();
        var browser = IDP.signIn(mvc, "viewer");

        for (var path : List.of("/bff/session", "/bff/incidents/" + ID + "/view")) {
            var response = mvc.perform(MockMvcRequestBuilders.get(path).cookie(browser.session()))
                    .andExpect(status().isOk())
                    .andReturn().getResponse();
            assertThat(response.getContentAsString() + response.getHeaderNames().stream()
                    .map(name -> String.join(",", response.getHeaders(name))).toList())
                    .doesNotContain(IDP.accessToken("viewer"), IDP.refreshToken("viewer"), "access_token", "eyJ");
        }
        mvc.perform(MockMvcRequestBuilders.get("/bff/session").cookie(browser.session()))
                .andExpect(jsonPath("$.username").value("viewer"))
                .andExpect(jsonPath("$.roles[0]").value("VIEWER"));
    }

    /** Redis stores sessions with Java serialization, which the in-memory store of the tests would not reveal. */
    @Test
    void everySessionAttributeCanBeStoredInRedis() throws Exception {
        var cookie = IDP.signIn(mvc, "viewer").session();
        var id = new String(Base64.getDecoder().decode(cookie.getValue()), StandardCharsets.UTF_8);
        var session = sessions.findById(id);

        assertThat(session.getAttributeNames()).hasSizeGreaterThanOrEqualTo(2);
        for (var name : session.getAttributeNames()) {
            try (var out = new ObjectOutputStream(OutputStream.nullOutputStream())) {
                out.writeObject(session.getAttribute(name));
            }
        }
    }

    @Test
    void postWithoutTheCsrfTokenIsRefused() throws Exception {
        var browser = IDP.signIn(mvc, "engineer");

        mvc.perform(MockMvcRequestBuilders.post("/bff/remediations/{id}/approve", ID).cookie(browser.session()))
                .andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.post("/bff/remediations/{id}/approve", ID)
                        .cookie(browser.session(), browser.csrf()).header("X-XSRF-TOKEN", "forged"))
                .andExpect(status().isForbidden());

        GATEWAY.verify(0, postRequestedFor(urlPathMatching("/api/.*")));
    }

    @Test
    void logoutEndsTheSessionHereAndAtTheIdentityProvider() throws Exception {
        var browser = IDP.signIn(mvc, "viewer");
        GATEWAY.stubFor(post(urlPathEqualTo("/idp/logout")).willReturn(aResponse().withStatus(204)));

        mvc.perform(MockMvcRequestBuilders.post("/bff/logout")
                        .cookie(browser.session(), browser.csrf()).header("X-XSRF-TOKEN", browser.csrf().getValue()))
                .andExpect(status().isNoContent());

        GATEWAY.verify(postRequestedFor(urlPathEqualTo("/idp/logout")));
        mvc.perform(MockMvcRequestBuilders.get("/bff/session").cookie(browser.session()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void failingDiagnosisServiceGivesADegradedView() throws Exception {
        stubHappyPath();
        GATEWAY.stubFor(get(urlPathEqualTo(DIAGNOSIS)).willReturn(aResponse().withStatus(503)));

        view().andExpect(status().isOk())
                .andExpect(jsonPath("$.degraded").value(true))
                .andExpect(jsonPath("$.unavailable[0]").value("diagnosis"))
                .andExpect(jsonPath("$.remediations[0].status").value("PENDING_APPROVAL"));
    }

    @Test
    void slowRemediationServiceTimesOutIntoADegradedView() throws Exception {
        stubHappyPath();
        GATEWAY.stubFor(get(urlPathEqualTo(REMEDIATIONS)).willReturn(okJson("[]").withFixedDelay(2_000)));

        view().andExpect(status().isOk())
                .andExpect(jsonPath("$.degraded").value(true))
                .andExpect(jsonPath("$.unavailable[0]").value("remediations"))
                .andExpect(jsonPath("$.remediations").isEmpty());
    }

    @Test
    void missingDiagnosisIsNotADegradation() throws Exception {
        stubHappyPath();
        GATEWAY.stubFor(get(urlPathEqualTo(DIAGNOSIS)).willReturn(aResponse().withStatus(404)));

        view().andExpect(status().isOk())
                .andExpect(jsonPath("$.degraded").value(false))
                .andExpect(jsonPath("$.diagnosis").doesNotExist());
    }

    @Test
    void unknownIncidentIsA404Problem() throws Exception {
        GATEWAY.stubFor(get(urlPathEqualTo(INCIDENT)).willReturn(aResponse().withStatus(404)));

        view().andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.dependency").value("incidents"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void openCircuitAnswers503WithoutCallingTheGateway() throws Exception {
        breakers.circuitBreaker("incidents", "downstream").transitionToOpenState();

        view().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("urn:triage:problem:downstream-unavailable"));

        GATEWAY.verify(0, getRequestedFor(urlPathMatching("/api/.*")));
    }

    @Test
    void oversizedOrNonJsonBodiesAreRefusedBeforeTheGateway() throws Exception {
        mvc.perform(as("engineer", MockMvcRequestBuilders.post("/bff/failures/airflow"))
                        .contentType(MediaType.APPLICATION_JSON).content("x".repeat(262_145)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(as("engineer", MockMvcRequestBuilders.post("/bff/remediations/{id}/reject", ID))
                        .contentType(MediaType.TEXT_PLAIN).content("reason"))
                .andExpect(status().isUnsupportedMediaType());

        GATEWAY.verify(0, postRequestedFor(urlPathMatching("/api/.*")));
    }

    /** An unreachable list is an error the UI shows, never an empty list. */
    @Test
    void failingIncidentServiceMakesTheListAnErrorProblem() throws Exception {
        GATEWAY.stubFor(get(urlPathEqualTo("/api/v1/incidents")).willReturn(aResponse().withStatus(503)));

        mvc.perform(as("viewer", MockMvcRequestBuilders.get("/bff/incidents")))
                .andExpect(status().is5xxServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.dependency").value("incidents"));
    }

    @Test
    void unreachableGatewayIsA502Problem() throws Exception {
        GATEWAY.stubFor(get(urlPathEqualTo(INCIDENT))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

        view().andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.type").value("urn:triage:problem:downstream-unavailable"));
    }

    @Test
    void failingDownstreamOnAWriteIsAProblemNamingTheDependency() throws Exception {
        GATEWAY.stubFor(post(urlPathMatching("/api/v1/.*")).willReturn(aResponse().withStatus(503)));

        mvc.perform(as("engineer", MockMvcRequestBuilders.post("/bff/remediations/{id}/approve", ID)))
                .andExpect(status().is5xxServerError())
                .andExpect(jsonPath("$.dependency").value("remediations"));
        mvc.perform(as("engineer", MockMvcRequestBuilders.post("/bff/failures/airflow"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pipelineId\":\"p\",\"taskId\":\"t\",\"runId\":\"r\","
                                + "\"failedAt\":\"2026-01-01T00:00:00Z\",\"errorMessage\":\"e\"}"))
                .andExpect(status().is5xxServerError())
                .andExpect(jsonPath("$.dependency").value("ingestion"));
    }

    @Test
    void onlyEngineersMayApprove() throws Exception {
        var approve = REMEDIATIONS + "/" + ID + "/approve";
        GATEWAY.stubFor(post(urlPathEqualTo(approve)).willReturn(okJson("{\"status\":\"SUCCEEDED\"}")));

        mvc.perform(as("viewer", MockMvcRequestBuilders.post("/bff/remediations/{id}/approve", ID)))
                .andExpect(status().isForbidden());
        mvc.perform(as("engineer", MockMvcRequestBuilders.post("/bff/remediations/{id}/approve", ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        GATEWAY.verify(1, postRequestedFor(urlPathEqualTo(approve))
                .withHeader("Authorization", equalTo("Bearer " + IDP.accessToken("engineer"))));
    }
}
