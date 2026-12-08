package com.publicissapient.triage.diagnosis.archive;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(LogAttachmentController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class,
        LogAttachmentControllerTest.Settings.class})
class LogAttachmentControllerTest {

    @TestConfiguration
    static class Settings {
        @Bean
        LogArchiveProperties logArchiveProperties() {
            return new LogArchiveProperties(true, "http://store", null, "b", "r", "k", "s", Duration.ofMinutes(5));
        }
    }

    private final UUID incident = UUID.randomUUID();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private LogArchive archive;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void anEngineerGetsAUrlForTheOwnTenantOnly() throws Exception {
        when(archive.downloadUrl(LogArchive.incidentLogKey("acme", incident), Duration.ofMinutes(5)))
                .thenReturn(Optional.of(URI.create("http://store/b/object?sig=1")));

        mvc.perform(get("/api/v1/diagnoses/{id}/log-url", incident).with(caller("ENGINEER", "acme")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("http://store/b/object?sig=1"));
        mvc.perform(get("/api/v1/diagnoses/{id}/log-url", incident).with(caller("ENGINEER", "globex")))
                .andExpect(status().isNotFound());
    }

    @Test
    void aViewerAndATokenWithoutTenantAreForbidden() throws Exception {
        when(archive.downloadUrl(any(), any())).thenReturn(Optional.of(URI.create("http://store/x")));

        mvc.perform(get("/api/v1/diagnoses/{id}/log-url", incident).with(caller("VIEWER", "acme")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/diagnoses/{id}/log-url", incident).with(caller("ENGINEER", "")))
                .andExpect(status().isForbidden());
    }

    private static RequestPostProcessor caller(String role, String tenant) {
        return jwt().jwt(token -> token.claim("tenant_id", tenant))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
