package com.publicissapient.triage.bff;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.tomakehurst.wiremock.WireMockServer;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcBuilderCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The HTTP surface of the BFF: actuator probes are public, the browser API needs a session, state changes also need
 * the CSRF token, and no token ever reaches the browser. Unlike the stateless services this uses the full context, so
 * that the real actuator endpoints and the real sign-in flow are what is tested.
 */
@SpringBootTest
@AutoConfigureMockMvc
// Spring Boot switches metrics export off in tests, which would remove /actuator/prometheus.
@AutoConfigureObservability(tracing = false)
@ActiveProfiles("test")
class BffSecurityTest {

    private static final Pattern JWT = Pattern.compile("eyJ[\\w-]*\\.[\\w-]*\\.[\\w-]*");
    // Same line only: the bare "WWW-Authenticate: Bearer" challenge of a refused request carries no token.
    private static final Pattern BEARER = Pattern.compile("(?i)bearer[ \\t]+[\\w.~+/-]+=*");
    private static final String ID = "11111111-1111-1111-1111-111111111111";

    private static final WireMockServer GATEWAY = new WireMockServer(wireMockConfig().dynamicPort());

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

    /** Keeps every response of a test, including those of the sign-in flow, for the token leak check. */
    @TestConfiguration
    static class ResponseRecorder {

        static final List<MockHttpServletResponse> RESPONSES = new CopyOnWriteArrayList<>();

        @Bean
        MockMvcBuilderCustomizer recordResponses() {
            return builder -> builder.alwaysDo(result -> RESPONSES.add(result.getResponse()));
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @BeforeEach
    void reset() {
        GATEWAY.resetAll();
        ResponseRecorder.RESPONSES.clear();
    }

    private record Route(HttpMethod method, String path) {
    }

    /** Every controller route under /bff, read from Spring MVC so that a new endpoint is covered automatically. */
    private List<Route> bffRoutes() {
        var routes = new ArrayList<Route>();
        mappings.getHandlerMethods().keySet().forEach(info -> info.getPathPatternsCondition().getPatternValues()
                .stream()
                .filter(pattern -> pattern.startsWith("/bff/"))
                .forEach(pattern -> info.getMethodsCondition().getMethods().forEach(method -> routes.add(
                        new Route(method.asHttpMethod(), pattern.replaceAll("\\{[^}]+}", ID))))));
        assertThat(routes).extracting(Route::path).contains(
                "/bff/session",
                "/bff/incidents",
                "/bff/incidents/" + ID + "/view",
                "/bff/remediations/" + ID + "/approve",
                "/bff/remediations/" + ID + "/reject",
                "/bff/failures/" + ID);
        return routes;
    }

    /** The CSRF cookie that an anonymous browser receives with its first (refused) request. */
    private Cookie anonymousCsrf() throws Exception {
        var cookie = mvc.perform(get("/bff/session")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private static MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request, Cookie csrf) {
        return request.cookie(csrf).header("X-XSRF-TOKEN", csrf.getValue());
    }

    @Test
    void healthAndProbesAreReachableWithoutSession() throws Exception {
        for (var path : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        }
        mvc.perform(get("/actuator/info")).andExpect(status().isOk());
    }

    @Test
    void prometheusIsReachableWithoutSession() throws Exception {
        var response = mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse();

        assertThat(response.getContentAsString()).contains("jvm_memory_used_bytes");
    }

    @Test
    void otherPathsWithoutSessionAreUnauthorised() throws Exception {
        var csrf = anonymousCsrf();
        var routes = bffRoutes();
        routes.add(new Route(HttpMethod.GET, "/bff/anything"));
        routes.add(new Route(HttpMethod.PUT, "/bff/anything"));
        routes.add(new Route(HttpMethod.DELETE, "/bff/anything"));
        routes.add(new Route(HttpMethod.GET, "/bff/logout"));
        routes.add(new Route(HttpMethod.GET, "/actuator"));
        routes.add(new Route(HttpMethod.GET, "/actuator/env"));
        routes.add(new Route(HttpMethod.GET, "/api/v1/anything"));

        for (var route : routes) {
            // The CSRF token gets state-changing requests past the CSRF filter, so that authentication decides.
            var response = mvc.perform(withCsrf(request(route.method(), route.path()), csrf))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).as(route.toString()).isEqualTo(401);
            assertThat(response.getContentType()).as(route.toString())
                    .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        }
        assertThat(GATEWAY.getAllServeEvents()).isEmpty();
    }

    @Test
    void stateChangeWithoutSessionAndWithoutCsrfTokenIsForbidden() throws Exception {
        // The CSRF filter runs before authentication, so the answer is 403 here and not 401.
        for (var method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE)) {
            mvc.perform(request(method, "/bff/remediations/{id}/approve", ID)).andExpect(status().isForbidden());
        }
        mvc.perform(post("/bff/logout")).andExpect(status().isForbidden());

        assertThat(GATEWAY.getAllServeEvents()).isEmpty();
    }

    /** The three /bff paths that must work before a session exists. */
    @Test
    void signInAndSignOutPathsBehaveAsDocumentedWithoutSession() throws Exception {
        var start = mvc.perform(get("/bff/oauth2/authorization/triage-bff"))
                .andExpect(status().isFound())
                .andReturn().getResponse();
        assertThat(start.getRedirectedUrl()).contains("/protocol/openid-connect/auth?");

        mvc.perform(get("/bff/login/oauth2/code/triage-bff"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost:8087/?error=signin"));

        // Logout is idempotent: with a valid CSRF token and nothing to end it answers 204.
        mvc.perform(withCsrf(post("/bff/logout"), anonymousCsrf())).andExpect(status().isNoContent());

        assertThat(GATEWAY.getAllServeEvents()).isEmpty();
    }

    @Test
    void stateChangeWithSessionButWithoutCsrfTokenIsForbidden() throws Exception {
        // An engineer is allowed to make these calls, so only the missing token can explain the 403.
        var browser = IDP.signIn(mvc, "engineer");
        GATEWAY.resetRequests();
        var routes = bffRoutes();
        routes.removeIf(route -> route.method() == HttpMethod.GET);
        routes.add(new Route(HttpMethod.POST, "/bff/logout"));
        routes.add(new Route(HttpMethod.PUT, "/bff/remediations/" + ID + "/approve"));
        routes.add(new Route(HttpMethod.PATCH, "/bff/remediations/" + ID + "/approve"));
        routes.add(new Route(HttpMethod.DELETE, "/bff/remediations/" + ID + "/approve"));

        for (var route : routes) {
            // Neither no token at all nor the cookie alone, which a cross-site request would carry, is enough.
            for (var cookies : List.of(new Cookie[] {browser.session()},
                    new Cookie[] {browser.session(), browser.csrf()})) {
                var response = mvc.perform(request(route.method(), route.path()).cookie(cookies))
                        .andReturn().getResponse();
                assertThat(response.getStatus()).as(route.toString()).isEqualTo(403);
            }
        }

        assertThat(GATEWAY.getAllServeEvents()).isEmpty();
        mvc.perform(get("/bff/session").cookie(browser.session())).andExpect(status().isOk());
    }

    @Test
    void noResponseBodyHeaderOrCookieCarriesAToken() throws Exception {
        var browser = IDP.signIn(mvc, "engineer");
        GATEWAY.stubFor(any(anyUrl()).atPriority(10).willReturn(okJson("{}")));
        GATEWAY.stubFor(any(urlPathMatching("/api/v1/remediations/.*/reject"))
                .willReturn(aResponse().withStatus(503)));

        mvc.perform(get("/bff/session").cookie(browser.session())).andExpect(status().isOk());
        mvc.perform(get("/bff/incidents").cookie(browser.session())).andExpect(status().isOk());
        mvc.perform(get("/bff/incidents/{id}/view", ID).cookie(browser.session()));
        mvc.perform(withCsrf(post("/bff/remediations/{id}/approve", ID).cookie(browser.session()), browser.csrf()))
                .andExpect(status().isOk());
        mvc.perform(withCsrf(post("/bff/remediations/{id}/reject", ID).cookie(browser.session()), browser.csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"no\"}"));
        mvc.perform(withCsrf(post("/bff/failures/airflow").cookie(browser.session()), browser.csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}"));
        mvc.perform(post("/bff/remediations/{id}/approve", ID).cookie(browser.session()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/bff/session")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
        mvc.perform(withCsrf(post("/bff/logout").cookie(browser.session()), browser.csrf()))
                .andExpect(status().isNoContent());

        // The relayed calls really carried the token, so there was something to leak.
        assertThat(GATEWAY.getAllServeEvents()).anySatisfy(event -> assertThat(
                event.getRequest().getHeader("Authorization"))
                .isEqualTo("Bearer " + IDP.accessToken("engineer")));
        assertThat(ResponseRecorder.RESPONSES).hasSizeGreaterThanOrEqualTo(14)
                .anySatisfy(response -> assertThat(response.getHeaders("Set-Cookie")).isNotEmpty());
        for (var response : ResponseRecorder.RESPONSES) {
            var text = new StringBuilder(response.getContentAsString());
            // Set-Cookie is one of the headers.
            response.getHeaderNames().forEach(name -> response.getHeaders(name)
                    .forEach(value -> text.append('\n').append(name).append(": ").append(value)));
            assertThat(text.toString())
                    .doesNotContainPattern(JWT)
                    .doesNotContainPattern(BEARER)
                    .doesNotContain(IDP.accessToken("engineer"), IDP.refreshToken("engineer"));
        }
    }

    /** Guards the leak check itself: a pattern that matches nothing would always pass. */
    @Test
    void leakPatternsRecogniseTokens() {
        var sample = String.join(".", "ey" + "JhbGciOiJSUzI1NiJ9", "ey" + "JzdWIiOiJ4In0", "c2ln");
        assertThat("{\"id_token\":\"" + sample + "\"}").containsPattern(JWT);
        assertThat("Authorization: " + "Bearer " + java.util.UUID.randomUUID()).containsPattern(BEARER);
        assertThat("WWW-Authenticate: Bearer\nContent-Type: text/plain").doesNotContainPattern(BEARER);
    }
}
