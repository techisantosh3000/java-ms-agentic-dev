package com.publicissapient.triage.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class JwtRoleConverterTest {

    private final JwtRoleConverter converter = new JwtRoleConverter();

    @Test
    void mapsRealmRolesToAuthoritiesAndUsesThePreferredUsername() {
        var jwt = Jwt.withTokenValue("t").header("alg", "none")
                .claim("realm_access", Map.of("roles", List.of("engineer")))
                .claim("preferred_username", "alice")
                .build();

        var authentication = converter.convert(jwt);

        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_ENGINEER");
        assertThat(authentication.getName()).isEqualTo("alice");
    }

    @Test
    void grantsNoAuthoritiesWithoutRealmAccessAndFallsBackToTheSubject() {
        var jwt = Jwt.withTokenValue("t").header("alg", "none").subject("user-42").build();

        var authentication = converter.convert(jwt);

        assertThat(authentication.getAuthorities()).isEmpty();
        assertThat(authentication.getName()).isEqualTo("user-42");
    }
}
