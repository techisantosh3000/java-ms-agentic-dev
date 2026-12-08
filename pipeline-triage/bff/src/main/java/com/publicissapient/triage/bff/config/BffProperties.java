package com.publicissapient.triage.bff.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param gatewayUrl     base URL of the API gateway
 * @param publicUrl      origin the browser uses (the frontend, which proxies {@code /bff})
 * @param cookieSecure   whether the session and CSRF cookies carry the Secure attribute
 * @param issuer         expected issuer of the ID token (the public Keycloak realm URL)
 * @param logoutUri      Keycloak end-session endpoint as reachable from the BFF
 * @param connectTimeout limit for opening a connection
 * @param readTimeout    limit for each read call
 * @param writeTimeout   limit for each state-changing call (an approval may execute the remediation)
 */
@ConfigurationProperties("bff")
public record BffProperties(
        @DefaultValue("http://localhost:8080") URI gatewayUrl,
        @DefaultValue("http://localhost:8087") String publicUrl,
        @DefaultValue("true") boolean cookieSecure,
        @DefaultValue("http://localhost:8180/realms/triage") String issuer,
        @DefaultValue("http://localhost:8180/realms/triage/protocol/openid-connect/logout") URI logoutUri,
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("3s") Duration readTimeout,
        @DefaultValue("10s") Duration writeTimeout) {
}
