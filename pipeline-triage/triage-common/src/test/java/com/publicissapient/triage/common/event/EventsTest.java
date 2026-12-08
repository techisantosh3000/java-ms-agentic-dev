package com.publicissapient.triage.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class EventsTest {

    @Test
    void factoryFillsEventIdTypeAndTimestamp() {
        var before = Instant.now();

        var event = IncidentOpenedEvent.of(UUID.randomUUID(), "fp", Orchestrator.GENERIC, "sales", "load", "run-1",
                "boom", Severity.LOW, "corr", "incident-service");

        assertThat(event.eventId()).isNotNull();
        assertThat(event.eventType()).isEqualTo(Topics.INCIDENT_OPENED);
        assertThat(event.occurredAt()).isBetween(before, Instant.now());
        assertThat(event.correlationId()).isEqualTo("corr");
        assertThat(event.source()).isEqualTo("incident-service");
    }

    @ParameterizedTest
    @EnumSource(ActionStatus.class)
    void remediationEventTypeFollowsStatus(ActionStatus status) {
        var event = RemediationEvent.of(UUID.randomUUID(), UUID.randomUUID(), ActionType.MANUAL_FIX, status, 1,
                "fix", null, "corr", "remediation-service");

        assertThat(event.eventType()).isEqualTo(status == ActionStatus.PENDING_APPROVAL
                ? Topics.REMEDIATION_PROPOSED
                : Topics.REMEDIATION_EXECUTED);
    }

    @ParameterizedTest
    @ValueSource(doubles = {1.5, -0.1, Double.NaN})
    void confidenceOutsideZeroToOneThrows(double confidence) {
        assertThatThrownBy(() -> diagnosed(confidence)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, 1.0})
    void confidenceBoundsAreAccepted(double confidence) {
        assertThat(diagnosed(confidence).confidence()).isEqualTo(confidence);
    }

    @Test
    void missingRequiredIdThrows() {
        assertThatThrownBy(() -> IncidentResolvedEvent.of(null, "fp", RootCauseCategory.UNKNOWN, "fixed", "alice",
                false, "corr", "incident-service"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("incidentId");
    }

    @Test
    void dlqAppendsSuffix() {
        assertThat(Topics.dlq(Topics.INCIDENT_OPENED)).isEqualTo("incident.opened.v1.dlq");
    }

    private static IncidentDiagnosedEvent diagnosed(double confidence) {
        return IncidentDiagnosedEvent.of(UUID.randomUUID(), "fp", Orchestrator.AIRFLOW, "sales", "run-1",
                RootCauseCategory.UNKNOWN, confidence, DiagnosisSource.FALLBACK, "unknown", null, "corr",
                "diagnosis-service");
    }
}
