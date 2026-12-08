package com.publicissapient.triage.common.audit;

import com.publicissapient.triage.common.security.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Writes one JSON line per security-relevant event to the logger {@code AUDIT}. Only identifiers are recorded:
 * never tokens, headers, query strings or payloads.
 */
public final class AuditLogger {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");
    private static final ObjectMapper JSON = new ObjectMapper();

    private AuditLogger() {
    }

    /** Records an event for the caller bound to this thread, or for {@code system} when there is none. */
    public static void record(String event, String resource, String outcome) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var entry = new LinkedHashMap<String, String>();
        entry.put("event", event);
        entry.put("actor", authentication == null ? "system" : authentication.getName());
        entry.put("role", authentication == null ? "SYSTEM" : roles(authentication));
        entry.put("tenant", tenant(authentication));
        entry.put("resource", resource);
        entry.put("outcome", outcome);
        entry.put("correlationId", CorrelationIdFilter.current());
        try {
            AUDIT.info(JSON.writeValueAsString(entry));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise an audit entry", e);
        }
    }

    private static String roles(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .sorted()
                .collect(Collectors.joining(","));
    }

    private static String tenant(Authentication authentication) {
        var bound = TenantContext.current();
        if (bound.isPresent()) {
            return bound.get();
        }
        if (authentication instanceof JwtAuthenticationToken jwt) {
            var tenant = jwt.getToken().getClaimAsString("tenant_id");
            if (tenant != null) {
                return tenant;
            }
        }
        return "none";
    }
}
