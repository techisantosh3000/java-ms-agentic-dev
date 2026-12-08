package com.publicissapient.triage.bff.config;

import com.publicissapient.triage.common.security.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.filter.OncePerRequestFilter;

/** Binds the signed-in user's tenant to the logging context. The services enforce it from the relayed token. */
final class SessionTenantFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof OidcUser user) {
                TenantContext.set(user.getClaimAsString(TenantContext.CLAIM));
            }
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
