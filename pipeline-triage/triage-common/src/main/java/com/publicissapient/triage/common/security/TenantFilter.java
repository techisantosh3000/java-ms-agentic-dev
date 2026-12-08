package com.publicissapient.triage.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.filter.OncePerRequestFilter;

/** Binds the token's {@code tenant_id} claim to {@link TenantContext}; a token without one is rejected with 403. */
final class TenantFilter extends OncePerRequestFilter {

    private final AccessDeniedHandler denied;

    TenantFilter(AccessDeniedHandler denied) {
        this.denied = denied;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + "/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
                var tenant = jwt.getToken().getClaimAsString(TenantContext.CLAIM);
                if (!TenantContext.isValid(tenant)) {
                    denied.handle(request, response, new AccessDeniedException("Token has no valid tenant_id claim"));
                    return;
                }
                TenantContext.set(tenant);
            }
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
