package com.publicissapient.triage.diagnosis.bdd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.diagnosis.config.DiagnosisChainConfig;
import com.publicissapient.triage.diagnosis.domain.RuleClassifier;
import com.publicissapient.triage.diagnosis.llm.LlmClient;
import com.publicissapient.triage.diagnosis.llm.LlmResponseParser;
import com.publicissapient.triage.diagnosis.llm.PromptFactory;
import com.publicissapient.triage.diagnosis.llm.StubLlmClient;
import com.publicissapient.triage.diagnosis.service.DiagnosisService;
import com.publicissapient.triage.diagnosis.service.KnownFixService;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Steps for the diagnosis chain; Cucumber creates a fresh instance per scenario. */
public class DiagnosisSteps {

    private static final String FINGERPRINT = "a".repeat(64);
    /** Matches no rule; the stub LLM answers DATA_QUALITY because it mentions null. */
    private static final String UNMATCHED_ERROR = "revenue check found 40% null amounts";
    private static final String CONFIRMED_FIX = "Backfill the missing amounts from the ledger, then re-run";

    private final List<IncidentDiagnosedEvent> diagnosed = new ArrayList<>();
    private final KnownFixService knownFixes;
    private final DiagnosisService service;

    private LlmClient llm = new StubLlmClient();
    private int llmCalls;

    public DiagnosisSteps() {
        var stores = new InMemoryStores();
        var publisher = mock(EventPublisher.class);
        when(publisher.publish(any(), any(), any())).thenAnswer(call -> {
            assertThat(call.<String>getArgument(0)).isEqualTo(Topics.INCIDENT_DIAGNOSED);
            diagnosed.add(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        LlmClient countingLlm = (system, user) -> {
            llmCalls++;
            return llm.complete(system, user);
        };
        var chains = new DiagnosisChainConfig();
        var classifier = new RuleClassifier();
        var prompts = new PromptFactory();
        var objectMapper = new ObjectMapper();
        var parser = new LlmResponseParser(objectMapper);
        knownFixes = new KnownFixService(stores.knownFixes(), stores.redis(), objectMapper,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        service = new DiagnosisService(
                stores.diagnoses(),
                chains.diagnosisChain(knownFixes, classifier, countingLlm, prompts, parser),
                chains.rediagnosisChain(classifier, countingLlm, prompts, parser),
                knownFixes,
                publisher,
                new SimpleMeterRegistry());
    }

    @Given("^incident\\.opened\\.v1 with '(.*)'$")
    public void incidentOpenedWith(String errorMessage) {
        openIncident(errorMessage);
    }

    @Then("^incident\\.diagnosed\\.v1 has category=(\\w+), source=(\\w+), confidence>=([\\d.]+)$")
    public void incidentDiagnosedHas(String category, String source, double minimumConfidence) {
        assertDiagnosis(source, category);
        assertThat(latest().confidence()).isGreaterThanOrEqualTo(minimumConfidence);
    }

    @Then("^incident\\.diagnosed\\.v1 has a suggested fix$")
    public void incidentDiagnosedHasASuggestedFix() {
        assertThat(latest().suggestedFix()).isNotBlank();
        assertThat(latest().confidence()).isBetween(0.0, 1.0);
    }

    @Given("^an error matching no rule and the stub LLM returns DATA_QUALITY 0\\.7$")
    public void anErrorMatchingNoRule() {
        assertThat(new RuleClassifier().classify(UNMATCHED_ERROR)).isEmpty();
        openIncident(UNMATCHED_ERROR);
        assertThat(llmCalls).isEqualTo(1);
        assertThat(latest().confidence()).isEqualTo(0.7);
    }

    @Then("^source=(\\w+) and category=(\\w+)$")
    public void sourceAndCategory(String source, String category) {
        assertDiagnosis(source, category);
    }

    @Then("invalid LLM JSON falls back to UNKNOWN with confidence {int}")
    public void invalidLlmJsonFallsBack(int confidence) {
        llm = (system, user) -> "{\"category\": \"DATA_QUALITY\", ";

        openIncident(UNMATCHED_ERROR);

        assertThat(llmCalls).isEqualTo(2);
        assertDiagnosis(DiagnosisSource.FALLBACK.name(), RootCauseCategory.UNKNOWN.name());
        assertThat(latest().confidence()).isEqualTo(confidence);
    }

    @Given("^incident\\.resolved\\.v1 with saveAsKnownFix=true for fingerprint F$")
    public void incidentResolvedSavingAKnownFix() {
        knownFixes.learnFrom(IncidentResolvedEvent.of(UUID.randomUUID(), FINGERPRINT,
                RootCauseCategory.DATA_QUALITY, CONFIRMED_FIX, "engineer", true, "corr-1", "bdd"));
    }

    @When("a new incident with F opens")
    public void aNewIncidentWithFOpens() {
        openIncident(UNMATCHED_ERROR);
    }

    @Then("^source=KNOWN_FIX and the LLM is not called$")
    public void theKnownFixIsUsedWithoutTheLlm() {
        assertDiagnosis(DiagnosisSource.KNOWN_FIX.name(), RootCauseCategory.DATA_QUALITY.name());
        assertThat(latest().suggestedFix()).isEqualTo(CONFIRMED_FIX);
        assertThat(llmCalls).isZero();
    }

    private void openIncident(String errorMessage) {
        var incidentId = UUID.randomUUID();
        service.onIncidentOpened(IncidentOpenedEvent.of(incidentId, FINGERPRINT, Orchestrator.AIRFLOW,
                "orders_daily", "load_orders", "run-1", errorMessage, Severity.LOW, "corr-1", "bdd"));
        assertThat(latest().incidentId()).isEqualTo(incidentId);
    }

    private void assertDiagnosis(String source, String category) {
        assertThat(latest().diagnosisSource()).isEqualTo(DiagnosisSource.valueOf(source));
        assertThat(latest().category()).isEqualTo(RootCauseCategory.valueOf(category));
    }

    private IncidentDiagnosedEvent latest() {
        assertThat(diagnosed).isNotEmpty();
        return diagnosed.getLast();
    }
}
