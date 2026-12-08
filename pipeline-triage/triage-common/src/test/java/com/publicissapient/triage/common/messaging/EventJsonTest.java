package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.TriageEvent;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class EventJsonTest {

    private final EventJson eventJson = new EventJson(JsonMapper.builder().findAndAddModules().build());

    static Stream<TriageEvent> events() {
        var incidentId = UUID.randomUUID();
        return Stream.of(
                failure(),
                IncidentOpenedEvent.of(incidentId, "fp", Orchestrator.ADF, "sales", "load", "run-1", "boom",
                        Severity.HIGH, "corr", "incident-service"),
                IncidentDiagnosedEvent.of(incidentId, "fp", Orchestrator.DATABRICKS, "sales", "run-1",
                        RootCauseCategory.SCHEMA_DRIFT, 0.9, DiagnosisSource.RULE, "column missing", "add column",
                        "corr", "diagnosis-service"),
                RemediationEvent.of(UUID.randomUUID(), incidentId, ActionType.AUTO_RETRY, ActionStatus.SUCCEEDED, 1,
                        null, null, "corr", "remediation-service"),
                IncidentResolvedEvent.of(incidentId, "fp", RootCauseCategory.TRANSIENT_INFRA, "auto-remediated",
                        "auto-retry", false, "corr", "incident-service"));
    }

    private static FailureReceivedEvent failure() {
        return FailureReceivedEvent.of(Orchestrator.AIRFLOW, "sales", "load", "run-1", 2,
                Instant.parse("2026-01-02T03:04:05Z"), "boom", "http://localhost/log", "fp", "corr",
                "ingestion-service");
    }

    @ParameterizedTest
    @MethodSource("events")
    void everyEventTypeSurvivesARoundTrip(TriageEvent event) {
        var json = eventJson.write(event);

        assertThat(eventJson.read(json, event.getClass())).isEqualTo(event);
    }

    @Test
    void orchestratorIsWrittenInLowercase() {
        assertThat(eventJson.write(failure())).contains("\"orchestrator\":\"airflow\"");
    }

    @Test
    void datesAreWrittenAsIsoStrings() {
        var event = failure();

        assertThat(eventJson.write(event))
                .contains("\"failedAt\":\"2026-01-02T03:04:05Z\"")
                .contains("\"occurredAt\":\"" + event.occurredAt() + "\"");
    }

    @Test
    void malformedJsonIsWrappedInEventSerializationException() {
        assertThatThrownBy(() -> eventJson.read("{not json", FailureReceivedEvent.class))
                .isInstanceOf(EventSerializationException.class);
    }
}
