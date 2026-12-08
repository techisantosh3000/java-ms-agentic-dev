package com.publicissapient.triage.remediation.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.security.JwtRoleConverter;
import com.publicissapient.triage.common.security.SecurityConfig;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.remediation.domain.RemediationAction;
import com.publicissapient.triage.remediation.domain.RemediationActionFactory;
import com.publicissapient.triage.remediation.domain.RemediationPolicy;
import com.publicissapient.triage.remediation.service.RemediationService;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(RemediationController.class)
@Import({SecurityConfig.class, JwtRoleConverter.class, GlobalExceptionHandler.class,
        RemediationExceptionHandler.class})
@ActiveProfiles("test")
class RemediationControllerTest {

    private static final String BASE = "/api/v1/remediations";
    private static final String POLICY = "/api/v1/remediation-policy";
    private static final String REJECT_BODY = """
            {"reason":"Needs a code change"}""";
    private static final String POLICY_BODY = """
            {"autoRetryCategories":["TRANSIENT_INFRA"],"minConfidence":0.9,"maxAttempts":2}""";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private RemediationService remediationService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void requestWithoutTokenIsUnauthorised() throws Exception {
        mvc.perform(get(BASE))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(remediationService);
    }

    @Test
    void viewerCanListTheApprovalQueue() throws Exception {
        var action = pendingAction();
        when(remediationService.list(eq(ActionStatus.PENDING_APPROVAL), isNull())).thenReturn(List.of(action));

        mvc.perform(get(BASE).param("status", "PENDING_APPROVAL").with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(action.getId().toString()))
                .andExpect(jsonPath("$[0].incidentId").value(action.getIncidentId().toString()))
                .andExpect(jsonPath("$[0].actionType").value("MANUAL_FIX"))
                .andExpect(jsonPath("$[0].status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$[0].attempt").value(1))
                .andExpect(jsonPath("$[0].createdAt").isString());
    }

    @Test
    void listCanBeFilteredByIncident() throws Exception {
        var incidentId = UUID.randomUUID();
        when(remediationService.list(null, incidentId)).thenReturn(List.of());

        mvc.perform(get(BASE).param("incidentId", incidentId.toString()).with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(remediationService).list(null, incidentId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=BOGUS", "incidentId=not-a-uuid"})
    void malformedFilterIsABadRequestWithoutParserDetails(String filter) throws Exception {
        var parts = filter.split("=");

        mvc.perform(get(BASE).param(parts[0], parts[1]).with(withRole("VIEWER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Malformed request"));

        verifyNoInteractions(remediationService);
    }

    @Test
    void viewerCannotApprove() throws Exception {
        mvc.perform(post(BASE + "/{id}/approve", UUID.randomUUID()).with(withRole("VIEWER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(remediationService);
    }

    @Test
    void engineerCanApprove() throws Exception {
        var action = pendingAction();
        action.approve("test-user");
        when(remediationService.approve(action.getId(), "test-user")).thenReturn(action);

        mvc.perform(post(BASE + "/{id}/approve", action.getId()).with(withRole("ENGINEER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value("test-user"));
    }

    @Test
    void approvingAnUnknownActionIsNotFound() throws Exception {
        when(remediationService.approve(any(), anyString())).thenThrow(new NotFoundException("no such action"));

        mvc.perform(post(BASE + "/{id}/approve", UUID.randomUUID()).with(withRole("ENGINEER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void approvingADecidedActionIsAConflict() throws Exception {
        when(remediationService.approve(any(), anyString()))
                .thenThrow(new IllegalStateTransitionException("already approved"));

        mvc.perform(post(BASE + "/{id}/approve", UUID.randomUUID()).with(withRole("ENGINEER")))
                .andExpect(status().isConflict())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.correlationId").isString());
    }

    @Test
    void losingAConcurrentApprovalIsAConflict() throws Exception {
        when(remediationService.approve(any(), anyString()))
                .thenThrow(new OptimisticLockingFailureException("stale version"));

        mvc.perform(post(BASE + "/{id}/approve", UUID.randomUUID()).with(withRole("ENGINEER")))
                .andExpect(status().isConflict());
    }

    @Test
    void engineerCanRejectWithAReason() throws Exception {
        var action = pendingAction();
        action.reject("test-user", "Needs a code change");
        when(remediationService.reject(action.getId(), "Needs a code change", "test-user")).thenReturn(action);

        mvc.perform(json(post(BASE + "/{id}/reject", action.getId()), REJECT_BODY).with(withRole("ENGINEER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.reason").value("Needs a code change"));
    }

    @Test
    void viewerCannotReject() throws Exception {
        mvc.perform(json(post(BASE + "/{id}/reject", UUID.randomUUID()), REJECT_BODY).with(withRole("VIEWER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(remediationService);
    }

    @Test
    void rejectingWithoutAUsableReasonIsABadRequest() throws Exception {
        mvc.perform(json(post(BASE + "/{id}/reject", UUID.randomUUID()), "{\"reason\":\"no\"}")
                        .with(withRole("ENGINEER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));

        verifyNoInteractions(remediationService);
    }

    @Test
    void viewerCanReadThePolicy() throws Exception {
        when(remediationService.getPolicy()).thenReturn(RemediationPolicy.defaults());

        mvc.perform(get(POLICY).with(withRole("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoRetryCategories.length()").value(2))
                .andExpect(jsonPath("$.minConfidence").value(0.8))
                .andExpect(jsonPath("$.maxAttempts").value(3))
                .andExpect(jsonPath("$.autoRetryEnabled").value(true));
    }

    @Test
    void adminCanUpdateThePolicyAndRetriesStayEnabledByDefault() throws Exception {
        var categories = Set.of(RootCauseCategory.TRANSIENT_INFRA);
        when(remediationService.updatePolicy(categories, 0.9, 2, true, "test-user"))
                .thenReturn(new RemediationPolicy(categories, 0.9, 2, true));

        mvc.perform(json(put(POLICY), POLICY_BODY).with(withRole("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoRetryCategories[0]").value("TRANSIENT_INFRA"))
                .andExpect(jsonPath("$.maxAttempts").value(2));
    }

    @Test
    void engineerCannotUpdateThePolicy() throws Exception {
        mvc.perform(json(put(POLICY), POLICY_BODY).with(withRole("ENGINEER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(remediationService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"autoRetryCategories\":[\"TRANSIENT_INFRA\"],\"minConfidence\":0.4,\"maxAttempts\":2}",
        "{\"autoRetryCategories\":[\"TRANSIENT_INFRA\"],\"minConfidence\":0.9,\"maxAttempts\":6}",
        "{\"autoRetryCategories\":[\"TRANSIENT_INFRA\"],\"minConfidence\":0.9}",
        "{\"minConfidence\":0.9,\"maxAttempts\":2}",
        "{\"autoRetryCategories\":[\"NOT_A_CATEGORY\"],\"minConfidence\":0.9,\"maxAttempts\":2}"
    })
    void invalidPolicyIsABadRequest(String body) throws Exception {
        mvc.perform(json(put(POLICY), body).with(withRole("ADMIN")))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(remediationService);
    }

    @Test
    void categoryRejectedByTheDomainIsABadRequest() throws Exception {
        when(remediationService.updatePolicy(any(), anyDouble(), anyInt(), anyBoolean(), anyString()))
                .thenThrow(new IllegalArgumentException("Category cannot be auto-retried: CODE_DEFECT"));

        mvc.perform(json(put(POLICY),
                        "{\"autoRetryCategories\":[\"CODE_DEFECT\"],\"minConfidence\":0.9,\"maxAttempts\":2}")
                        .with(withRole("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Category cannot be auto-retried: CODE_DEFECT"));
    }

    private static RemediationAction pendingAction() {
        var event = IncidentDiagnosedEvent.of(UUID.randomUUID(), "fingerprint", Orchestrator.AIRFLOW,
                "sales_daily", "run-1", RootCauseCategory.SCHEMA_DRIFT, 0.9, DiagnosisSource.RULE,
                "A column is missing", "Add the column", "corr-1", "diagnosis-service");
        return RemediationActionFactory.from(event, RemediationPolicy.defaults(), 0);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static JwtRequestPostProcessor withRole(String role) {
        return jwt()
                .jwt(token -> token.claim("tenant_id", "default").subject("test-user"))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
