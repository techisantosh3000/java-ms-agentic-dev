package com.publicissapient.triage.diagnosis.web;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.diagnosis.domain.Diagnosis;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.service.DiagnosisService;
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

@WebMvcTest(DiagnosisController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class DiagnosisControllerTest {

    private static final String BASE = "/api/v1/diagnoses/";

    private final UUID incidentId = UUID.randomUUID();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private DiagnosisService diagnosisService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void requestWithoutTokenIsUnauthorised() throws Exception {
        mvc.perform(get(BASE + incidentId))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(diagnosisService);
    }

    @Test
    void viewerCanGetADiagnosis() throws Exception {
        var diagnosis = Diagnosis.of(
                new DiagnosisRequest(incidentId, "d".repeat(64), Orchestrator.AIRFLOW, "sales_daily", "load", "x"),
                "run-1",
                new DiagnosisResult(RootCauseCategory.SCHEMA_DRIFT, 0.9, DiagnosisSource.LLM, "A column moved",
                        "Refresh the schema", 120));
        when(diagnosisService.get(incidentId)).thenReturn(diagnosis);

        mvc.perform(get(BASE + incidentId).with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(diagnosis.getId().toString()))
                .andExpect(jsonPath("$.incidentId").value(incidentId.toString()))
                .andExpect(jsonPath("$.category").value("SCHEMA_DRIFT"))
                .andExpect(jsonPath("$.confidence").value(0.9))
                .andExpect(jsonPath("$.source").value("LLM"))
                .andExpect(jsonPath("$.explanation").value("A column moved"))
                .andExpect(jsonPath("$.suggestedFix").value("Refresh the schema"))
                .andExpect(jsonPath("$.llmLatencyMs").value(120))
                .andExpect(jsonPath("$.createdAt").isString())
                .andExpect(jsonPath("$.errorMessage").doesNotExist());
    }

    @Test
    void unknownDiagnosisIsNotFound() throws Exception {
        when(diagnosisService.get(incidentId)).thenThrow(new NotFoundException("No diagnosis"));

        mvc.perform(get(BASE + incidentId).with(withRole("VIEWER")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.correlationId").isString());
    }

    @Test
    void malformedIncidentIdIsBadRequest() throws Exception {
        mvc.perform(get(BASE + "not-a-uuid").with(withRole("VIEWER")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(diagnosisService);
    }

    @Test
    void viewerCannotRediagnose() throws Exception {
        mvc.perform(post(BASE + incidentId + "/rediagnose").with(withRole("VIEWER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(diagnosisService);
    }

    @Test
    void engineerCanRediagnose() throws Exception {
        mvc.perform(post(BASE + incidentId + "/rediagnose").with(withRole("ENGINEER")))
                .andExpect(status().isAccepted());

        verify(diagnosisService).rediagnose(incidentId);
    }

    @Test
    void rediagnosingAnUnknownIncidentIsNotFound() throws Exception {
        doThrow(new NotFoundException("No diagnosis")).when(diagnosisService).rediagnose(incidentId);

        mvc.perform(post(BASE + incidentId + "/rediagnose").with(withRole("ENGINEER")))
                .andExpect(status().isNotFound());
    }

    private static JwtRequestPostProcessor withRole(String role) {
        return jwt().jwt(t -> t.claim("tenant_id", "default")).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
