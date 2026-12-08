package com.publicissapient.triage.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.audit.AuditCapture;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringJUnitWebConfig(SecurityConfigTest.TestApp.class)
class SecurityConfigTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class, ProbeController.class})
    static class TestApp {

        @Bean
        ObjectMapper objectMapper() {
            return Jackson2ObjectMapperBuilder.json().build();
        }

        @Bean
        JwtDecoder jwtDecoder() {
            return mock(JwtDecoder.class);
        }
    }

    @RestController
    static class ProbeController {

        @GetMapping("/viewer")
        @PreAuthorize("hasRole('VIEWER')")
        String viewer() {
            return "ok";
        }

        @GetMapping("/ingest")
        @PreAuthorize("hasRole('INGESTOR')")
        String ingest() {
            return "ok";
        }

        @PostMapping("/things/{id}/approve")
        String approve() {
            return "ok";
        }

        @GetMapping("/actuator/info")
        String info() {
            return "ok";
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void anonymousRequestGets401ProblemJson() throws Exception {
        mvc.perform(get("/viewer"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.type").value("urn:triage:problem:unauthorized"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void actuatorInfoIsPublic() throws Exception {
        mvc.perform(get("/actuator/info")).andExpect(status().isOk());
    }

    @Test
    void adminInheritsViewerAccess() throws Exception {
        mvc.perform(get("/viewer").with(role("ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void ingestorIsOutsideTheHierarchy() throws Exception {
        mvc.perform(get("/viewer").with(role("INGESTOR"))).andExpect(status().isForbidden());
        mvc.perform(get("/ingest").with(role("ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("urn:triage:problem:access-denied"));
    }

    @Test
    void deniedRequestsAreAudited() throws Exception {
        try (var audit = new AuditCapture()) {
            mvc.perform(get("/viewer")).andExpect(status().isUnauthorized());
            mvc.perform(get("/viewer").with(role("INGESTOR"))).andExpect(status().isForbidden());

            assertThat(audit.lines())
                    .anySatisfy(line -> assertThat(line)
                            .contains("\"event\":\"authentication\"", "\"outcome\":\"failure\""))
                    .anySatisfy(line -> assertThat(line)
                            .contains("\"event\":\"access.denied\"", "\"role\":\"ROLE_INGESTOR\""));
        }
    }

    @Test
    void stateChangeIsAuditedWithoutTheToken() throws Exception {
        try (var audit = new AuditCapture()) {
            mvc.perform(post("/things/7/approve")
                    .with(jwt().jwt(token -> token.claim("tenant_id", "default")
                                    .tokenValue(java.util.UUID.randomUUID().toString()))
                            .authorities(new SimpleGrantedAuthority("ROLE_ENGINEER")))).andExpect(status().isOk());

            assertThat(audit.lines())
                    .anySatisfy(line -> assertThat(line)
                            .contains("\"event\":\"approve\"", "\"actor\":\"user\"", "\"tenant\":\"default\"",
                                    "\"resource\":\"POST /things/7/approve\"", "\"outcome\":\"success\"",
                                    "\"correlationId\""))
                    .allSatisfy(line -> assertThat(line).doesNotContain("opaque-test-value"));
        }
    }

    @Test
    void responsesCarrySecurityHeaders() throws Exception {
        mvc.perform(get("/viewer").secure(true).with(role("VIEWER")))
                .andExpect(header().string("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy",
                        "default-src 'none'; frame-ancestors 'none'"));
    }

    @Test
    void otherActuatorEndpointsAreDeniedEvenToAdmins() throws Exception {
        mvc.perform(get("/actuator/env").with(role("ADMIN"))).andExpect(status().isForbidden());
    }

    private static RequestPostProcessor role(String role) {
        return jwt().jwt(t -> t.claim("tenant_id", "default")).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
