package com.publicissapient.triage.common.security;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** Maps the Keycloak claim {@code realm_access.roles} to {@code ROLE_*} authorities. */
@Component
public class JwtRoleConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        var username = jwt.getClaimAsString("preferred_username");
        var principal = username != null ? username : jwt.getSubject();
        return new JwtAuthenticationToken(jwt, authorities(jwt), principal);
    }

    private static List<GrantedAuthority> authorities(Jwt jwt) {
        if (jwt.getClaims().get("realm_access") instanceof Map<?, ?> realmAccess
                && realmAccess.get("roles") instanceof Collection<?> roles) {
            return roles.stream()
                    .filter(String.class::isInstance)
                    .map(role -> "ROLE_" + ((String) role).toUpperCase(Locale.ROOT))
                    .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                    .toList();
        }
        return List.of();
    }
}
