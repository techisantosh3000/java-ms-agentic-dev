package com.publicissapient.triage.gateway.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.Principal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;

/**
 * Edge authentication events as one JSON line each on the {@code AUDIT} logger, with the same fields as the services.
 * Tokens, headers other than the correlation id, and query strings are never logged.
 */
final class GatewayAudit {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");
    private static final ObjectMapper JSON = new ObjectMapper();

    private GatewayAudit() {
    }

    /** @param user the authenticated caller, or {@code null} when authentication failed */
    static void record(ServerWebExchange exchange, String event, Principal user, String outcome) {
        var request = exchange.getRequest();
        var jwt = user instanceof JwtAuthenticationToken token ? token.getToken() : null;
        var correlationId = request.getHeaders().getFirst("X-Correlation-Id");
        var entry = new LinkedHashMap<String, String>();
        entry.put("event", event);
        entry.put("actor", user == null ? "anonymous" : user.getName());
        entry.put("role", roles(jwt));
        entry.put("tenant", jwt != null && jwt.hasClaim("tenant_id") ? jwt.getClaimAsString("tenant_id") : "none");
        entry.put("resource", request.getMethod() + " " + request.getPath().value());
        entry.put("outcome", outcome);
        // Without a caller-supplied header the line carries the server's own request id.
        entry.put("correlationId", correlationId == null ? request.getId() : correlationId);
        try {
            AUDIT.info(JSON.writeValueAsString(entry));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise an audit entry", e);
        }
    }

    /** Keycloak realm roles, in the {@code ROLE_} form the services record. */
    private static String roles(Jwt jwt) {
        if (jwt != null && jwt.getClaims().get("realm_access") instanceof Map<?, ?> access
                && access.get("roles") instanceof Collection<?> roles) {
            return roles.stream().map(role -> "ROLE_" + role).sorted().collect(Collectors.joining(","));
        }
        return "NONE";
    }
}
