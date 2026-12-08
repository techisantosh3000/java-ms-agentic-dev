package com.publicissapient.triage.bff.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.security.ProblemSecurityHandler;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.authority.mapping.GrantedAuthoritiesMapper;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * Session-based browser security. The BFF is a confidential OAuth2 client (authorization code flow with PKCE); the
 * tokens stay in the server-side session and the browser holds only an HttpOnly session cookie and a CSRF token.
 */
@Configuration
@EnableMethodSecurity
public class BffSecurityConfig {

    public static final String REGISTRATION = "triage-bff";
    public static final String SESSION_COOKIE = "TRIAGE_SESSION";

    @Bean
    static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("ROLE_ADMIN > ROLE_ENGINEER\nROLE_ENGINEER > ROLE_VIEWER");
    }

    @Bean
    SecurityFilterChain bffSecurity(HttpSecurity http, ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientRepository clients, BffProperties properties, ObjectMapper json,
            KeycloakLogoutHandler keycloakLogout, CookieSerializer cookies) throws Exception {
        var problems = new ProblemSecurityHandler(json);
        // A cookie that names a session which has ended (expired, or logged out) is expired in the browser too.
        AuthenticationEntryPoint signInRequired = (request, response, failure) -> {
            if (request.getRequestedSessionId() != null && !request.isRequestedSessionIdValid()) {
                cookies.writeCookieValue(new CookieSerializer.CookieValue(request, response, ""));
            }
            problems.commence(request, response, failure);
        };
        var authorizationRequests =
                new DefaultOAuth2AuthorizationRequestResolver(registrations, "/bff/oauth2/authorization");
        authorizationRequests.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        var csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfTokens.setCookiePath("/");
        csrfTokens.setCookieCustomizer(cookie -> cookie.secure(properties.cookieSecure()).sameSite("Lax"));
        // The single-page app echoes the cookie value in X-XSRF-TOKEN; a null attribute name issues it eagerly.
        var csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);
        return http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens).csrfTokenRequestHandler(csrfHandler))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/actuator/**").denyAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'none'; frame-ancestors 'none'")))
                // Refused calls are not saved for replay (sign-in always returns to the app), so a 401
                // opens no session.
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                // API calls get 401 problem+json; the app then navigates to the authorization endpoint.
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(signInRequired)
                        .accessDeniedHandler(problems))
                .oauth2Login(login -> login
                        .authorizationEndpoint(endpoint -> endpoint
                                .authorizationRequestResolver(authorizationRequests))
                        .redirectionEndpoint(endpoint -> endpoint.baseUri("/bff/login/oauth2/code/*"))
                        .authorizedClientRepository(clients)
                        .loginPage("/bff/oauth2/authorization/" + REGISTRATION)
                        .defaultSuccessUrl(properties.publicUrl() + "/", true)
                        .failureUrl(properties.publicUrl() + "/?error=signin"))
                .logout(logout -> logout
                        .logoutUrl("/bff/logout")
                        .addLogoutHandler(keycloakLogout)
                        .deleteCookies(SESSION_COOKIE)
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.setStatus(HttpStatus.NO_CONTENT.value())))
                .addFilterBefore(new SessionTenantFilter(), AuthorizationFilter.class)
                .build();
    }

    /** Tokens are part of the session, so every replica sees them and logout removes them. */
    @Bean
    OAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    @Bean
    OAuth2AuthorizedClientManager authorizedClientManager(ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientRepository clients) {
        var manager = new DefaultOAuth2AuthorizedClientManager(registrations, clients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .authorizationCode()
                .refreshToken()
                .build());
        return manager;
    }

    /** Endpoints are configured one by one (public and in-cluster URLs differ), so the issuer is checked here. */
    @Bean
    JwtDecoderFactory<ClientRegistration> idTokenDecoderFactory(BffProperties properties) {
        var factory = new OidcIdTokenDecoderFactory();
        factory.setJwtValidatorFactory(registration -> new DelegatingOAuth2TokenValidator<Jwt>(
                new OidcIdTokenValidator(registration), new JwtIssuerValidator(properties.issuer())));
        return factory;
    }

    /** Maps the ID token claim {@code realm_access.roles} to {@code ROLE_*}. */
    @Bean
    GrantedAuthoritiesMapper realmRoles() {
        return authorities -> {
            var mapped = new HashSet<GrantedAuthority>(authorities);
            for (var authority : authorities) {
                if (authority instanceof OidcUserAuthority user
                        && user.getIdToken().getClaims().get("realm_access") instanceof Map<?, ?> access
                        && access.get("roles") instanceof Collection<?> roles) {
                    roles.forEach(role -> mapped.add(new SimpleGrantedAuthority(
                            "ROLE_" + String.valueOf(role).toUpperCase(Locale.ROOT))));
                }
            }
            return mapped;
        };
    }

    @Bean
    CookieSerializer cookieSerializer(BffProperties properties) {
        var cookies = new DefaultCookieSerializer();
        cookies.setCookieName(SESSION_COOKIE);
        cookies.setCookiePath("/");
        cookies.setUseHttpOnlyCookie(true);
        cookies.setUseSecureCookie(properties.cookieSecure());
        cookies.setSameSite("Lax");
        return cookies;
    }
}
