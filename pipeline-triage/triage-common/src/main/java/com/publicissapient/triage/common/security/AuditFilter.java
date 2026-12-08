package com.publicissapient.triage.common.security;

import com.publicissapient.triage.common.audit.AuditLogger;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Audits authenticated requests: the successful authentication, a refused access (403) and every state-changing
 * call with its result. Failed authentication is audited by {@link ProblemSecurityHandler}.
 */
final class AuditFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            chain.doFilter(request, response);
            return;
        }
        var resource = request.getMethod() + " " + request.getRequestURI();
        AuditLogger.record("authentication", resource, "success");
        var completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            if (response.getStatus() == HttpServletResponse.SC_FORBIDDEN) {
                AuditLogger.record("access.denied", resource, "denied");
            } else if (MUTATING.contains(request.getMethod())) {
                var succeeded = completed && response.getStatus() < 400;
                AuditLogger.record(action(request), resource, succeeded ? "success" : "failure");
            }
        }
    }

    private static String action(HttpServletRequest request) {
        var path = request.getRequestURI();
        if (path.contains("/webhooks/")) {
            return "ingest";
        }
        return switch (request.getMethod()) {
            case "PUT", "PATCH" -> "update";
            case "DELETE" -> "delete";
            default -> path.substring(path.lastIndexOf('/') + 1);
        };
    }
}
