package com.publicissapient.triage.bff.client;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

/** The access token of the caller's server-side session, refreshed when it has expired. */
@Component
public class SessionAccessToken {

    private final OAuth2AuthorizedClientManager manager;

    public SessionAccessToken(OAuth2AuthorizedClientManager manager) {
        this.manager = manager;
    }

    public String value() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof OAuth2AuthenticationToken user)
                || !(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes web)) {
            throw expired(null);
        }
        var request = OAuth2AuthorizeRequest
                .withClientRegistrationId(user.getAuthorizedClientRegistrationId())
                .principal(user)
                .attribute(HttpServletRequest.class.getName(), web.getRequest())
                .attribute(HttpServletResponse.class.getName(), web.getResponse())
                .build();
        try {
            var client = manager.authorize(request);
            if (client == null) {
                throw expired(null);
            }
            return client.getAccessToken().getTokenValue();
        } catch (OAuth2AuthorizationException e) {
            var session = web.getRequest().getSession(false);
            if (session != null) {
                session.invalidate();
            }
            throw expired(e);
        }
    }

    private static ResponseStatusException expired(Throwable cause) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The session has ended: sign in again", cause);
    }
}
