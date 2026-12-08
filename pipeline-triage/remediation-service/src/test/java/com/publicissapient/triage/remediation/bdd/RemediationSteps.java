package com.publicissapient.triage.remediation.bdd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.remediation.domain.RemediationAction;
import com.publicissapient.triage.remediation.orchestrator.OrchestratorClient;
import com.publicissapient.triage.remediation.orchestrator.RetryOutcome;
import com.publicissapient.triage.remediation.service.RemediationService;
import com.publicissapient.triage.remediation.web.RejectRequest;
import com.publicissapient.triage.remediation.web.RemediationController;
import io.cucumber.java.After;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

/** Steps for the remediation workflow; Cucumber creates a fresh instance per scenario. */
public class RemediationSteps {

    private final InMemoryRemediationRepositories repositories = new InMemoryRemediationRepositories();
    private final List<Published> published = new ArrayList<>();
    private final List<String> retriedRuns = new ArrayList<>();
    /** The real controller behind the interceptor that enforces its {@code @PreAuthorize} rules. */
    private final RemediationController controller;
    private final RemediationService service;

    private boolean orchestratorAccepts = true;

    public RemediationSteps() {
        var publisher = mock(EventPublisher.class);
        when(publisher.publish(any(), any(), any())).thenAnswer(call -> {
            published.add(new Published(call.getArgument(0), call.getArgument(2)));
            return CompletableFuture.completedFuture(null);
        });
        OrchestratorClient orchestrator = (type, pipelineId, runId) -> {
            retriedRuns.add(runId);
            return new RetryOutcome(orchestratorAccepts, "answer from the fake orchestrator");
        };
        service = new RemediationService(repositories.actions(), repositories.policies(), orchestrator, publisher,
                mock(PlatformTransactionManager.class), new SimpleMeterRegistry());
        var proxy = new ProxyFactory(new RemediationController(service));
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        controller = (RemediationController) proxy.getProxy();
    }

    @After
    public void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Given("^category=(\\w+), confidence=([\\d.]+) and attempt (\\d+)$")
    public void aDiagnosisWithConfidenceAndAttempt(String category, double confidence, int attempt) {
        diagnose(RootCauseCategory.valueOf(category), confidence);
        assertThat(action().getAttempt()).isEqualTo(attempt);
    }

    @Given("^the orchestrator (accepts|refuses) retries$")
    public void theOrchestratorAnswersRetries(String answer) {
        orchestratorAccepts = "accepts".equals(answer);
    }

    @Given("^category=(\\w+)$")
    public void aDiagnosisOfCategory(String category) {
        // A high confidence shows that the category alone is what requires the approval.
        diagnose(RootCauseCategory.valueOf(category), 0.95);
    }

    @Then("an AUTO_RETRY action is executed via OrchestratorClient")
    public void anAutoRetryIsExecuted() {
        assertThat(action().getActionType()).isEqualTo(ActionType.AUTO_RETRY);
        assertThat(retriedRuns).containsExactly("run-1");
    }

    @Then("^remediation\\.executed\\.v1 has status=(\\w+)$")
    public void remediationExecutedHasStatus(String status) {
        assertThat(executedStatuses()).last().isEqualTo(ActionStatus.valueOf(status));
    }

    @Then("^the action is PENDING_APPROVAL and remediation\\.proposed\\.v1 is published$")
    public void theActionIsPendingAndProposed() {
        assertThat(action().getStatus()).isEqualTo(ActionStatus.PENDING_APPROVAL);
        assertThat(published).singleElement().satisfies(message -> {
            assertThat(message.topic()).isEqualTo(Topics.REMEDIATION_PROPOSED);
            assertThat(message.event().actionId()).isEqualTo(action().getId());
            assertThat(message.event().status()).isEqualTo(ActionStatus.PENDING_APPROVAL);
        });
        assertThat(retriedRuns).isEmpty();
    }

    @When("an ENGINEER approves")
    public void anEngineerApproves() {
        var engineer = signIn("engineer", "ROLE_ENGINEER");
        controller.approve(action().getId(), engineer);
    }

    @When("an ENGINEER rejects")
    public void anEngineerRejects() {
        var engineer = signIn("engineer", "ROLE_ENGINEER");
        controller.reject(action().getId(), new RejectRequest("The source schema is being rolled back"), engineer);
    }

    @Then("^status moves to EXECUTING then (\\w+)$")
    public void statusMovesToExecutingThen(String result) {
        assertThat(executedStatuses()).containsExactly(ActionStatus.EXECUTING, ActionStatus.valueOf(result));
        assertThat(action().getStatus()).isEqualTo(ActionStatus.valueOf(result));
        assertThat(retriedRuns).containsExactly("run-1");
    }

    @Then("a VIEWER approving gets {int}")
    public void aViewerApprovingGets(int expectedStatus) {
        var statusBefore = action().getStatus();
        var retriesBefore = retriedRuns.size();
        var viewer = signIn("viewer", "ROLE_VIEWER");

        int status;
        try {
            controller.approve(action().getId(), viewer);
            status = 200;
        } catch (AccessDeniedException ex) {
            status = new GlobalExceptionHandler().handleAccessDenied(ex).getStatus();
        }

        assertThat(status).isEqualTo(expectedStatus);
        assertThat(action().getStatus()).isEqualTo(statusBefore);
        assertThat(retriedRuns).hasSize(retriesBefore);
    }

    @Then("the action is REJECTED and the orchestrator is not called")
    public void theActionIsRejected() {
        assertThat(action().getStatus()).isEqualTo(ActionStatus.REJECTED);
        assertThat(executedStatuses()).containsExactly(ActionStatus.REJECTED);
        assertThat(retriedRuns).isEmpty();
    }

    private void diagnose(RootCauseCategory category, double confidence) {
        service.onDiagnosed(IncidentDiagnosedEvent.of(UUID.randomUUID(), "a".repeat(64), Orchestrator.AIRFLOW,
                "orders_daily", "run-1", category, confidence, DiagnosisSource.RULE, "matched a rule",
                "Apply the suggested fix, then re-run", "corr-1", "bdd"));
    }

    private RemediationAction action() {
        assertThat(repositories.storedActions()).hasSize(1);
        return repositories.storedActions().getFirst();
    }

    private List<ActionStatus> executedStatuses() {
        return published.stream()
                .filter(message -> message.topic().equals(Topics.REMEDIATION_EXECUTED))
                .map(message -> message.event().status())
                .toList();
    }

    private static Authentication signIn(String user, String role) {
        var authentication = new TestingAuthenticationToken(user, "n/a", role);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return authentication;
    }

    private record Published(String topic, RemediationEvent event) {
    }
}
