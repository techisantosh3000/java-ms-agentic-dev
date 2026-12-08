package com.publicissapient.triage.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class TenantFilterTest {

    private final TenantFilter filter = new TenantFilter(
            (request, response, denied) -> response.setStatus(HttpServletResponse.SC_FORBIDDEN));
    private final AtomicReference<String> seen = new AtomicReference<>();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private int callWith(String tenant) throws Exception {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("u");
        if (tenant != null) {
            jwt.claim("tenant_id", tenant);
        }
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt.build()));
        var response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/incidents"), response,
                new MockFilterChain() {
                    @Override
                    public void doFilter(jakarta.servlet.ServletRequest q, jakarta.servlet.ServletResponse r) {
                        seen.set(TenantContext.current().orElse(null));
                    }
                });
        return response.getStatus();
    }

    @Test
    void bindsTheClaimForTheRequestOnly() throws Exception {
        assertThat(callWith("acme")).isEqualTo(200);
        assertThat(seen).hasValue("acme");
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test
    void rejectsAMissingClaim() throws Exception {
        assertThat(callWith(null)).isEqualTo(403);
        assertThat(seen).hasValue(null);
    }

    @Test
    void rejectsTheReservedSystemTenant() throws Exception {
        assertThat(callWith(TenantContext.SYSTEM)).isEqualTo(403);
    }
}
