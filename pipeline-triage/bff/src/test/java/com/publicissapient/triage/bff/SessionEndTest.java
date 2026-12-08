package com.publicissapient.triage.bff;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Negative path over real HTTP: a session that was logged out, that expired, or whose tokens can no longer be renewed
 * answers 401, the browser is told to drop the session cookie, no token reaches the browser, and signing in again
 * works.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SessionEndTest {

    private static final String COOKIE = "TRIAGE_SESSION";
    private static final Pattern JWT_SHAPE =
            Pattern.compile("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*");
    /** Gateway and identity provider in one server. */
    private static final WireMockServer STUB = new WireMockServer(wireMockConfig().dynamicPort());

    /** One signing key for the class: the application context, and with it the cached key set, is shared. */
    private static final RSAKey KEY;

    static {
        STUB.start();
        try {
            KEY = new RSAKeyGenerator(2048).keyID("end").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        var provider = "spring.security.oauth2.client.provider.triage-bff.";
        registry.add("bff.gateway-url", STUB::baseUrl);
        registry.add("bff.logout-uri", () -> STUB.baseUrl() + "/idp/logout");
        registry.add(provider + "authorization-uri", () -> STUB.baseUrl() + "/idp/auth");
        registry.add(provider + "token-uri", () -> STUB.baseUrl() + "/idp/token");
        registry.add(provider + "jwk-set-uri", () -> STUB.baseUrl() + "/idp/certs");
    }

    @AfterAll
    static void stop() {
        STUB.stop();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private SessionRepository<? extends Session> sessions;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private final List<String> seenByBrowser = new ArrayList<>();

    @BeforeEach
    void identityProvider() {
        STUB.resetAll();
        STUB.stubFor(get(urlPathEqualTo("/idp/certs"))
                .willReturn(okJson(new JWKSet(KEY.toPublicJWK()).toString())));
        STUB.stubFor(get(urlPathEqualTo("/api/v1/incidents")).willReturn(okJson("{\"content\":[]}")));
        STUB.stubFor(post(urlPathEqualTo("/idp/logout")).willReturn(aResponse().withStatus(204)));
    }

    @Test
    void aLoggedOutSessionIsRefusedAndASecondLoginWorks() throws Exception {
        signIn(300);
        var stale = cookies.get(COOKIE);
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(200);

        var logout = browse("POST", "/bff/logout");

        assertThat(logout.statusCode()).isEqualTo(204);
        assertCookieCleared(logout);
        // A copy of the old cookie is replayed.
        cookies.put(COOKIE, stale);
        var refused = browse("GET", "/bff/incidents");
        assertThat(refused.statusCode()).isEqualTo(401);
        assertCookieCleared(refused);
        STUB.verify(1, getRequestedFor(urlPathEqualTo("/api/v1/incidents")));

        signIn(300);
        assertThat(cookies.get(COOKIE)).isNotEqualTo(stale);
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(200);
        assertNoTokenWasSent();
    }

    @Test
    void anIdleSessionThatExpiredIsRefusedAndASecondLoginWorks() throws Exception {
        signIn(300);
        expire(sessions, new String(Base64.getDecoder().decode(cookies.get(COOKIE)), StandardCharsets.UTF_8));

        var refused = browse("GET", "/bff/incidents");

        assertThat(refused.statusCode()).isEqualTo(401);
        assertCookieCleared(refused);
        STUB.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/incidents")));

        signIn(300);
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(200);
        assertNoTokenWasSent();
    }

    @Test
    void aSessionWhoseTokensCannotBeRenewedIsEndedWith401() throws Exception {
        // The access token is already inside the client's clock skew, and the provider refuses the refresh.
        signIn(1);
        var stale = cookies.get(COOKIE);
        STUB.stubFor(post(urlPathEqualTo("/idp/token")).withRequestBody(containing("grant_type=refresh_token"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"invalid_grant\"}")));

        var refused = browse("GET", "/bff/incidents");

        assertThat(refused.statusCode()).isEqualTo(401);
        assertCookieCleared(refused);
        STUB.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/incidents")));
        cookies.put(COOKIE, stale);
        assertThat(browse("GET", "/bff/session").statusCode()).isEqualTo(401);

        signIn(300);
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(200);
        assertNoTokenWasSent();
    }

    private static <S extends Session> void expire(SessionRepository<S> repository, String id) {
        var session = repository.findById(id);
        assertThat(session).as("the signed-in session").isNotNull();
        session.setLastAccessedTime(Instant.now().minus(Duration.ofDays(2)));
        repository.save(session);
    }

    private static void assertCookieCleared(HttpResponse<?> response) {
        assertThat(response.headers().allValues("set-cookie"))
                .anySatisfy(cookie -> assertThat(cookie).startsWith(COOKIE + "=;").contains("Max-Age=0"));
    }

    private void assertNoTokenWasSent() {
        assertThat(seenByBrowser).isNotEmpty().allSatisfy(response -> {
            assertThat(JWT_SHAPE.matcher(response).find()).as("JWT-shaped text sent to the browser").isFalse();
            assertThat(response.contains("Bearer ey")).as("bearer token sent to the browser").isFalse();
        });
    }

    /** The authorization-code flow: BFF, identity provider, BFF callback. */
    private void signIn(int accessTokenSeconds) throws Exception {
        var start = browse("GET", "/bff/oauth2/authorization/triage-bff");
        var query = UriComponentsBuilder.fromUri(URI.create(location(start))).build(true).getQueryParams();
        var access = jwt(Map.of("typ", "Bearer"));
        var refresh = jwt(Map.of("typ", "Refresh"));
        var id = jwt(Map.of("nonce", decode(query.getFirst("nonce"))));
        STUB.stubFor(post(urlPathEqualTo("/idp/token")).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("{\"token_type\":\"Bearer\",\"expires_in\":" + accessTokenSeconds
                        + ",\"scope\":\"openid profile\",\"access_token\":\"" + access + "\",\"refresh_token\":\""
                        + refresh + "\",\"id_token\":\"" + id + "\"}")));
        var signedIn = browse("GET", "/bff/login/oauth2/code/triage-bff?code=" + UUID.randomUUID() + "&state="
                + URLEncoder.encode(decode(query.getFirst("state")), StandardCharsets.UTF_8));
        assertThat(location(signedIn)).isEqualTo("http://localhost:8087/");
    }

    /** A request as the browser would send it: its cookies, and the CSRF header on a POST. Never a token. */
    private HttpResponse<String> browse(String method, String pathAndQuery) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream()
                    .map(cookie -> cookie.getKey() + "=" + cookie.getValue()).collect(Collectors.joining("; ")));
        }
        if (method.equals("POST")) {
            request.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"));
        }
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        seenByBrowser.add(response.statusCode() + " " + response.headers().map() + " " + response.body());
        for (var header : response.headers().allValues("set-cookie")) {
            var pair = header.split(";", 2)[0].split("=", 2);
            if (pair[1].isEmpty()) {
                cookies.remove(pair[0]);
            } else {
                cookies.put(pair[0], pair[1]);
            }
        }
        return response;
    }

    private static String location(HttpResponse<?> response) {
        return response.headers().firstValue("location").orElseThrow();
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private String jwt(Map<String, String> extra) throws JOSEException {
        var now = System.currentTimeMillis();
        var claims = new JWTClaimsSet.Builder()
                .issuer("http://localhost:8180/realms/triage")
                .subject("viewer")
                .audience("triage-bff")
                .jwtID(UUID.randomUUID().toString())
                .issueTime(new Date(now))
                .expirationTime(new Date(now + 60_000))
                .claim("preferred_username", "viewer")
                .claim("realm_access", Map.of("roles", List.of("VIEWER")));
        extra.forEach(claims::claim);
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("end").build(), claims.build());
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }
}
