package com.publicissapient.triage.bff.web;

import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Who is signed in: what the browser needs to render, and never a token. */
@RestController
public class SessionController {

    public record SessionView(String username, List<String> roles) {

        public SessionView {
            roles = List.copyOf(roles);
        }
    }

    @GetMapping("/bff/session")
    public SessionView session(OAuth2AuthenticationToken user) {
        var roles = user.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring("ROLE_".length()))
                .sorted()
                .toList();
        return new SessionView(user.getName(), roles);
    }
}
