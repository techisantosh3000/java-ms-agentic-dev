package com.publicissapient.triage.incident.bdd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.event.TriageEvent;
import com.publicissapient.triage.common.exception.IllegalStateTransitionException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.common.web.GlobalExceptionHandler;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.service.IncidentMetrics;
import com.publicissapient.triage.incident.service.IncidentService;
import com.publicissapient.triage.incident.web.IncidentController;
import com.publicissapient.triage.incident.web.IncidentResponse;
import com.publicissapient.triage.incident.web.ResolveRequest;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;

/** Steps for incident de-duplication and resolution; Cucumber creates a fresh instance per scenario. */
public class IncidentSteps {

    private final InMemoryIncidentRepository incidents = new InMemoryIncidentRepository();
    private final List<Published> published = new ArrayList<>();
    private final IncidentService service;
    private final IncidentController controller;

    private Incident incident;
    private int occurrencesBefore;
    private IncidentResponse response;

    public IncidentSteps() {
        var publisher = mock(EventPublisher.class);
        when(publisher.publish(any(), any(), any())).thenAnswer(call -> {
            published.add(new Published(call.getArgument(0), call.getArgument(2)));
            return CompletableFuture.completedFuture(null);
        });
        var repository = incidents.repository();
        service = new IncidentService(repository, publisher, mock(PlatformTransactionManager.class),
                new IncidentMetrics(new SimpleMeterRegistry(), repository));
        controller = new IncidentController(service);
    }

    @Given("^an OPEN incident with fingerprint (\\w+)$")
    public void anOpenIncidentWithFingerprint(String name) {
        incident = incidents.save(Incident.open(failure(name, "run-1")));
        occurrencesBefore = incident.getOccurrenceCount();
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.OPEN);
    }

    @When("^another failure with fingerprint (\\w+) arrives$")
    public void anotherFailureWithFingerprintArrives(String name) {
        service.onFailure(failure(name, "run-2"));
    }

    @Then("occurrenceCount increases by {int}")
    public void occurrenceCountIncreasesBy(int increase) {
        assertThat(incident.getOccurrenceCount()).isEqualTo(occurrencesBefore + increase);
        assertThat(incidents.size()).isEqualTo(1);
    }

    @Then("^no incident\\.opened\\.v1 is published$")
    public void noIncidentOpenedIsPublished() {
        assertThat(published).extracting(Published::topic).doesNotContain(Topics.INCIDENT_OPENED);
    }

    @Given("a DIAGNOSED incident")
    public void aDiagnosedIncident() {
        incident = Incident.open(failure("F", "run-1"));
        incident.markDiagnosed(RootCauseCategory.SCHEMA_DRIFT, 0.9);
        incidents.save(incident);
    }

    @When("^POST /resolve with saveAsKnownFix=true$")
    public void postResolveSavingAsKnownFix() {
        response = resolve();
    }

    @Then("^status=RESOLVED and incident\\.resolved\\.v1 is published with saveAsKnownFix=true$")
    public void theIncidentIsResolvedAndAnnounced() {
        assertThat(response.status()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(incident.getStatus()).isEqualTo(IncidentStatus.RESOLVED);
        assertThat(published).singleElement().satisfies(message -> {
            assertThat(message.topic()).isEqualTo(Topics.INCIDENT_RESOLVED);
            assertThat(message.event()).isInstanceOfSatisfying(IncidentResolvedEvent.class, event -> {
                assertThat(event.incidentId()).isEqualTo(incident.getId());
                assertThat(event.saveAsKnownFix()).isTrue();
            });
        });
    }

    @Then("resolving a RESOLVED incident returns {int}")
    public void resolvingAResolvedIncidentReturns(int expectedStatus) {
        int status;
        try {
            resolve();
            status = 200;
        } catch (IllegalStateTransitionException ex) {
            status = new GlobalExceptionHandler().handleIllegalStateTransition(ex).getStatus();
        }
        assertThat(status).isEqualTo(expectedStatus);
        assertThat(published).hasSize(1);
    }

    private IncidentResponse resolve() {
        return controller.resolve(
                incident.getId(),
                new ResolveRequest("Added the missing column to the target model", true, null),
                new TestingAuthenticationToken("engineer", "n/a", "ROLE_ENGINEER"));
    }

    private static FailureReceivedEvent failure(String fingerprintName, String runId) {
        // Stretches the short name used in the feature file to the length of a SHA-256 fingerprint.
        var fingerprint = fingerprintName.toLowerCase(Locale.ROOT).repeat(64).substring(0, 64);
        return FailureReceivedEvent.of(Orchestrator.AIRFLOW, "orders_daily", "load_orders", runId, 1,
                Instant.now(), "column discount_pct does not exist", null, fingerprint, "corr-1", "bdd");
    }

    private record Published(String topic, TriageEvent event) {
    }
}
