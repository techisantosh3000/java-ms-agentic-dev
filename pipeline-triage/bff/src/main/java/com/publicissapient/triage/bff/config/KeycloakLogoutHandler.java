package com.publicissapient.triage.bff.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Ends the Keycloak session over the back channel, so that no token has to pass through the browser. */
@Component
public class KeycloakLogoutHandler implements LogoutHandler {

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakLogoutHandler.class);

    private final OAuth2AuthorizedClientRepository clients;
    private final BffProperties properties;
    private final RestClient http;

    public KeycloakLogoutHandler(OAuth2AuthorizedClientRepository clients, BffProperties properties,
            RestClient.Builder builder) {
        this.clients = clients;
        this.properties = properties;
        this.http = builder.build();
    }

    @Override
    public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        if (authentication == null) {
            return;
        }
        var client = clients.loadAuthorizedClient(BffSecurityConfig.REGISTRATION, authentication, request);
        var refreshToken = client == null ? null : client.getRefreshToken();
        if (refreshToken == null) {
            return;
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", client.getClientRegistration().getClientId());
        form.add("client_secret", client.getClientRegistration().getClientSecret());
        form.add("refresh_token", refreshToken.getTokenValue());
        try {
            http.post().uri(properties.logoutUri()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            // The local session ends anyway; the Keycloak session then expires by itself.
            LOG.warn("Keycloak logout failed: {}", e.getClass().getSimpleName());
        }
    }
}
