package com.publicissapient.triage.bff;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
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
import jakarta.servlet.http.Cookie;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;

/** Plays Keycloak: signs ID tokens with a key generated per run and drives the authorization code flow. */
final class TestIdentityProvider {

    record Browser(Cookie session, Cookie csrf) {
    }

    private final WireMockServer server;
    private final RSAKey key;
    private final Map<String, String> tokens = new ConcurrentHashMap<>();

    TestIdentityProvider(WireMockServer server) {
        this.server = server;
        try {
            this.key = new RSAKeyGenerator(2048).keyID("test").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    String accessToken(String role) {
        return tokens.computeIfAbsent("access-" + role, k -> k + "-" + UUID.randomUUID());
    }

    String refreshToken(String role) {
        return tokens.computeIfAbsent("refresh-" + role, k -> k + "-" + UUID.randomUUID());
    }

    Browser signIn(MockMvc mvc, String role) throws Exception {
        var start = mvc.perform(MockMvcRequestBuilders.get("/bff/oauth2/authorization/triage-bff"))
                .andReturn().getResponse();
        var query = UriComponentsBuilder.fromUriString(start.getRedirectedUrl()).build().getQueryParams();
        server.stubFor(get(urlPathEqualTo("/idp/certs")).willReturn(okJson(new JWKSet(key.toPublicJWK()).toString())));
        server.stubFor(post(urlPathEqualTo("/idp/token")).willReturn(okJson("""
                {"token_type":"Bearer","expires_in":300,"scope":"openid profile",
                 "access_token":"%s","refresh_token":"%s","id_token":"%s"}"""
                .formatted(accessToken(role), refreshToken(role), idToken(role, decode(query.getFirst("nonce")))))));

        var callback = mvc.perform(MockMvcRequestBuilders.get("/bff/login/oauth2/code/triage-bff")
                        .param("code", "code-" + UUID.randomUUID())
                        .param("state", decode(query.getFirst("state")))
                        .cookie(start.getCookie("TRIAGE_SESSION")))
                .andReturn().getResponse();
        assertThat(callback.getRedirectedUrl()).isEqualTo("http://localhost:8087/");
        var session = callback.getCookie("TRIAGE_SESSION");

        var first = mvc.perform(MockMvcRequestBuilders.get("/bff/session").cookie(session))
                .andReturn().getResponse();
        return new Browser(session, first.getCookie("XSRF-TOKEN"));
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private String idToken(String role, String nonce) throws JOSEException {
        var now = System.currentTimeMillis();
        var claims = new JWTClaimsSet.Builder()
                .issuer("http://localhost:8180/realms/triage")
                .subject(role)
                .audience("triage-bff")
                .issueTime(new Date(now))
                .expirationTime(new Date(now + 60_000))
                .claim("nonce", nonce)
                .claim("preferred_username", role)
                .claim("realm_access", Map.of("roles", List.of(role.toUpperCase())))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }
}
