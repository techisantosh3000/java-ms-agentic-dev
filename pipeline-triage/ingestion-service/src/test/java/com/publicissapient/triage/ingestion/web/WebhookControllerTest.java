package com.publicissapient.triage.ingestion.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.ingestion.domain.WebhookAccepted;
import com.publicissapient.triage.ingestion.service.IngestionService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(WebhookController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class,
        IngestionExceptionHandler.class})
@ActiveProfiles("test")
class WebhookControllerTest {

    private static final String FINGERPRINT = "a".repeat(64);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private IngestionService ingestionService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void ingestorWebhookIsAccepted() throws Exception {
        var eventId = UUID.randomUUID();
        when(ingestionService.ingest(eq(Orchestrator.AIRFLOW), any()))
                .thenReturn(new WebhookAccepted(eventId, FINGERPRINT, false));

        mvc.perform(webhook("airflow", "sales_daily_load").with(withRole("INGESTOR")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.fingerprint").value(FINGERPRINT))
                .andExpect(jsonPath("$.duplicate").value(false));
    }

    @Test
    void viewerIsForbidden() throws Exception {
        mvc.perform(webhook("airflow", "sales_daily_load").with(withRole("VIEWER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(ingestionService);
    }

    @Test
    void adminWithoutTheIngestorRoleIsForbidden() throws Exception {
        mvc.perform(webhook("airflow", "sales_daily_load").with(withRole("ADMIN")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(ingestionService);
    }

    @Test
    void requestWithoutTokenIsUnauthorised() throws Exception {
        mvc.perform(webhook("airflow", "sales_daily_load"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(ingestionService);
    }

    @Test
    void blankPipelineIdIsRejectedWithFieldErrors() throws Exception {
        mvc.perform(webhook("airflow", " ").with(withRole("INGESTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("pipelineId"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        verifyNoInteractions(ingestionService);
    }

    @Test
    void unknownOrchestratorIsRejected() throws Exception {
        mvc.perform(webhook("foo", "sales_daily_load").with(withRole("INGESTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        verifyNoInteractions(ingestionService);
    }

    private static JwtRequestPostProcessor withRole(String role) {
        return jwt().jwt(t -> t.claim("tenant_id", "default")).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static MockHttpServletRequestBuilder webhook(String orchestrator, String pipelineId) {
        return post("/api/v1/webhooks/{orchestrator}", orchestrator)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "pipelineId": "%s",
                          "taskId": "load_orders",
                          "runId": "scheduled__2026-11-26T02:00:00",
                          "failedAt": "2026-11-26T02:14:05Z",
                          "errorMessage": "AnalysisException: cannot resolve 'discount_pct'"
                        }
                        """.formatted(pipelineId));
    }
}
