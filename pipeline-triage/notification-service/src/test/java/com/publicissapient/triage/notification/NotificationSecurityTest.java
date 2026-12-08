package com.publicissapient.triage.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * notification-service is event-only (no REST API); this proves the shared {@link SecurityConfig}
 * still guards its HTTP surface: actuator probes are public, everything else needs a JWT.
 */
@WebMvcTest(controllers = NotificationSecurityTest.ActuatorProbeController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class,
        NotificationSecurityTest.ActuatorProbeController.class})
@ActiveProfiles("test")
class NotificationSecurityTest {

    /** Stands in for the actuator endpoints, which are not part of the web-slice context. */
    @RestController
    static class ActuatorProbeController {

        @GetMapping("/actuator/health")
        String health() {
            return "{\"status\":\"UP\"}";
        }

        @GetMapping("/actuator/prometheus")
        String prometheus() {
            return "# metrics";
        }
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void healthIsReachableWithoutToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void prometheusIsReachableWithoutToken() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
    }

    @Test
    void otherPathWithoutTokenIsUnauthorised() throws Exception {
        mvc.perform(get("/api/v1/anything")).andExpect(status().isUnauthorized());
    }

    @Test
    void otherPathWithValidJwtIsNotUnauthorised() throws Exception {
        int status = mvc.perform(get("/api/v1/anything")
                        .with(jwt().jwt(t -> t.claim("tenant_id", "default"))
                                .authorities(new SimpleGrantedAuthority("ROLE_VIEWER"))))
                .andReturn().getResponse().getStatus();

        assertThat(status).isNotEqualTo(HttpStatus.UNAUTHORIZED.value());
    }
}
