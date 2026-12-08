package com.publicissapient.triage.incident.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.service.IncidentService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(IncidentController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class IncidentControllerTest {

    private static final String BASE = "/api/v1/incidents";
    private static final String RESOLVE_BODY = """
            {"resolution":"Re-ran the load after fixing the schema","saveAsKnownFix":true,
             "confirmedCategory":"SCHEMA_DRIFT"}""";
    private static final String DISMISS_BODY = """
            {"reason":"Known flaky test pipeline"}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private IncidentService incidentService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void requestWithoutTokenIsUnauthorised() throws Exception {
        mvc.perform(get(BASE))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(incidentService);
    }

    @Test
    void viewerCanListIncidentsNewestFirstWithClampedSize() throws Exception {
        var incident = incident();
        when(incidentService.search(eq(IncidentStatus.OPEN), isNull(), any()))
                .thenReturn(new PageImpl<>(List.of(incident), PageRequest.of(0, 100), 1));

        mvc.perform(get(BASE).param("status", "OPEN").param("size", "500").with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(incident.getId().toString()))
                .andExpect(jsonPath("$.content[0].status").value("OPEN"))
                .andExpect(jsonPath("$.content[0].pipelineId").value("sales_daily"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(1));

        var pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(incidentService).search(eq(IncidentStatus.OPEN), isNull(), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
        assertThat(pageable.getValue().getSort().getOrderFor("openedAt"))
                .isNotNull()
                .extracting(Sort.Order::getDirection)
                .isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void viewerCanGetIncidentWithOccurrences() throws Exception {
        var incident = incident();
        when(incidentService.get(incident.getId())).thenReturn(incident);

        mvc.perform(get(BASE + "/" + incident.getId()).with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(incident.getId().toString()))
                .andExpect(jsonPath("$.occurrenceCount").value(1))
                .andExpect(jsonPath("$.occurrences[0].runId").value("run-1"))
                .andExpect(jsonPath("$.occurrences[0].errorMessage").value("Connection reset"));
    }

    @Test
    void viewerCannotResolve() throws Exception {
        mvc.perform(resolve(UUID.randomUUID(), RESOLVE_BODY).with(withRole("VIEWER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(incidentService);
    }

    @Test
    void engineerCanResolve() throws Exception {
        var incident = incident();
        incident.markDiagnosed(RootCauseCategory.SCHEMA_DRIFT, 0.9);
        incident.resolve("Re-ran the load after fixing the schema", "alice");
        when(incidentService.resolve(any(), anyString(), anyBoolean(), any(), anyString())).thenReturn(incident);

        mvc.perform(resolve(incident.getId(), RESOLVE_BODY).with(withRole("ENGINEER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        verify(incidentService).resolve(incident.getId(), "Re-ran the load after fixing the schema", true,
                RootCauseCategory.SCHEMA_DRIFT, "user");
    }

    @Test
    void adminCanResolveThroughRoleHierarchy() throws Exception {
        var incident = incident();
        incident.markDiagnosed(RootCauseCategory.SCHEMA_DRIFT, 0.9);
        incident.resolve("fixed", "admin");
        when(incidentService.resolve(any(), anyString(), anyBoolean(), any(), anyString())).thenReturn(incident);

        mvc.perform(resolve(incident.getId(), RESOLVE_BODY).with(withRole("ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void engineerCannotDismiss() throws Exception {
        mvc.perform(post(BASE + "/" + UUID.randomUUID() + "/dismiss")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DISMISS_BODY)
                        .with(withRole("ENGINEER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(incidentService);
    }

    @Test
    void adminCanDismiss() throws Exception {
        var incident = incident();
        incident.dismiss("Known flaky test pipeline");
        when(incidentService.dismiss(incident.getId(), "Known flaky test pipeline", "user")).thenReturn(incident);

        mvc.perform(post(BASE + "/" + incident.getId() + "/dismiss")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DISMISS_BODY)
                        .with(withRole("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISMISSED"));
    }

    @Test
    void unknownIncidentIsNotFoundProblem() throws Exception {
        var id = UUID.randomUUID();
        when(incidentService.get(id)).thenThrow(new NotFoundException("Incident " + id + " not found"));

        mvc.perform(get(BASE + "/" + id).with(withRole("VIEWER")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void illegalTransitionIsConflict() throws Exception {
        var id = UUID.randomUUID();
        when(incidentService.resolve(eq(id), anyString(), anyBoolean(), any(), anyString()))
                .thenThrow(new IllegalStateTransitionException("Incident cannot move from RESOLVED to RESOLVED"));

        mvc.perform(resolve(id, RESOLVE_BODY).with(withRole("ENGINEER")))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void blankResolutionIsBadRequestWithErrors() throws Exception {
        mvc.perform(resolve(UUID.randomUUID(), """
                        {"resolution":"   "}""").with(withRole("ENGINEER")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("resolution"));

        verifyNoInteractions(incidentService);
    }

    private static MockHttpServletRequestBuilder resolve(UUID id, String body) {
        return post(BASE + "/" + id + "/resolve").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static JwtRequestPostProcessor withRole(String role) {
        return jwt().jwt(t -> t.claim("tenant_id", "default")).authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static Incident incident() {
        return Incident.open(FailureReceivedEvent.of(Orchestrator.AIRFLOW, "sales_daily", "load", "run-1", 1,
                Instant.now(), "Connection reset", null, "f".repeat(64), "corr-1", "ingestion-service"));
    }
}
