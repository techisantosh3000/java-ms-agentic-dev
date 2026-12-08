package com.publicissapient.triage.bff;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Over real HTTP: sign in through an OIDC stand-in, call the BFF, renew, sign out. The gateway must receive the
 * session's
 * bearer token and nothing the browser can see may contain one.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BffTokenRelayE2ETest {

    private static final Pattern JWT_SHAPE =
            Pattern.compile("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*");
    /** Gateway and identity provider in one server. */
    private static final WireMockServer STUB = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        STUB.start();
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

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, String> cookies = new LinkedHashMap<>();
    /** Everything the browser was sent: status line, headers (cookies included) and body. */
    private final List<String> seenByBrowser = new ArrayList<>();

    @Test
    void theTokenStaysOnTheServerFromLoginToLogout() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("e2e").generate();
        var firstAccess = jwt(key, Map.of("typ", "Bearer"));
        var renewedAccess = jwt(key, Map.of("typ", "Bearer"));
        var refresh = jwt(key, Map.of("typ", "Refresh"));
        STUB.stubFor(get(urlPathEqualTo("/idp/certs"))
                .willReturn(okJson(new JWKSet(key.toPublicJWK()).toString())));
        STUB.stubFor(get(urlPathEqualTo("/api/v1/incidents")).willReturn(okJson("{\"content\":[]}")));
        STUB.stubFor(post(urlPathEqualTo("/idp/logout")).willReturn(aResponse().withStatus(204)));

        // No session: the BFF refuses the call and nothing reaches the gateway.
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(401);
        STUB.verify(0, com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(
                com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching("/api/.*")));
        cookies.clear();

        // Login: BFF -> identity provider -> BFF callback.
        var start = browse("GET", "/bff/oauth2/authorization/triage-bff");
        var authorize = URI.create(location(start));
        var query = UriComponentsBuilder.fromUri(authorize).build(true).getQueryParams();
        var state = decode(query.getFirst("state"));
        var idToken = jwt(key, Map.of("nonce", decode(query.getFirst("nonce"))));
        // Already expired for the client (inside its 60 s clock skew), so the first API call has to renew it.
        STUB.stubFor(post(urlPathEqualTo("/idp/token")).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson(tokenResponse(firstAccess, refresh, idToken, 1))));
        STUB.stubFor(post(urlPathEqualTo("/idp/token")).withRequestBody(containing("grant_type=refresh_token"))
                .willReturn(okJson(tokenResponse(renewedAccess, refresh, null, 300))));
        STUB.stubFor(get(urlPathEqualTo("/idp/auth")).willReturn(aResponse().withStatus(302).withHeader("Location",
                "http://localhost:" + port + "/bff/login/oauth2/code/triage-bff?code=" + UUID.randomUUID()
                        + "&state=" + java.net.URLEncoder.encode(state, StandardCharsets.UTF_8))));
        var consent = http.send(HttpRequest.newBuilder(authorize).build(), HttpResponse.BodyHandlers.ofString());
        var callback = URI.create(location(consent));
        var signedIn = browse("GET", callback.getRawPath() + "?" + callback.getRawQuery());
        assertThat(location(signedIn)).isEqualTo("http://localhost:8087/");
        STUB.verify(postRequestedFor(urlPathEqualTo("/idp/token")).withRequestBody(containing("code_verifier=")));

        // Relay and renewal.
        assertThat(browse("GET", "/bff/session").statusCode()).isEqualTo(200);
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(200);
        STUB.verify(getRequestedFor(urlPathEqualTo("/api/v1/incidents"))
                .withHeader("Authorization", equalTo("Bearer " + renewedAccess)));

        // Logout: the session and the identity provider session both end.
        assertThat(browse("POST", "/bff/logout").statusCode()).isEqualTo(204);
        STUB.verify(postRequestedFor(urlPathEqualTo("/idp/logout")));
        assertThat(browse("GET", "/bff/incidents").statusCode()).isEqualTo(401);
        STUB.verify(1, getRequestedFor(urlPathEqualTo("/api/v1/incidents")));

        assertThat(seenByBrowser).isNotEmpty().allSatisfy(response -> {
            assertThat(JWT_SHAPE.matcher(response).find()).as("JWT-shaped text sent to the browser").isFalse();
            assertThat(response.contains("Bearer ")).as("bearer token sent to the browser").isFalse();
        });
        assertThat(JWT_SHAPE.matcher(firstAccess).find()).as("the check recognises these tokens").isTrue();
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

    private static String tokenResponse(String access, String refresh, String id, int expiresIn) {
        var idField = id == null ? "" : ",\"id_token\":\"" + id + "\"";
        return "{\"token_type\":\"Bearer\",\"expires_in\":" + expiresIn + ",\"scope\":\"openid profile\","
                + "\"access_token\":\"" + access + "\",\"refresh_token\":\"" + refresh + "\"" + idField + "}";
    }

    private static String jwt(RSAKey key, Map<String, String> extra) throws JOSEException {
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
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("e2e").build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }
}
