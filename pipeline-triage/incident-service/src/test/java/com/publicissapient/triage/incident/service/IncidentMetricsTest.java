package com.publicissapient.triage.incident.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class IncidentMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final IncidentRepository incidents = mock(IncidentRepository.class);
    private final IncidentMetrics metrics = new IncidentMetrics(registry, incidents);

    @Test
    void recordsTheTimeBetweenOpeningAndDiagnosis() {
        var incident = Incident.open(failure());
        incident.markDiagnosed(RootCauseCategory.TRANSIENT_INFRA, 0.9);
        var expected = Duration.between(incident.getOpenedAt(), incident.getDiagnosedAt());

        metrics.recordDiagnosed(incident);

        var timer = registry.get("triage.incident.time.to.diagnose").timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.totalTime(TimeUnit.NANOSECONDS)).isEqualTo((double) expected.toNanos());
    }

    @Test
    void reportsOpenIncidentsForEverySeverity() {
        for (var severity : Severity.values()) {
            assertThat(openGauge(severity)).isZero();
        }
    }

    @Test
    void openIncidentsGaugeFollowsTheNonTerminalIncidentsOfItsSeverity() {
        when(incidents.countByStatusInAndSeverity(
                argThat(statuses -> statuses != null && statuses.size() == 3
                        && statuses.stream().noneMatch(IncidentStatus::isTerminal)),
                eq(Severity.HIGH)))
                .thenReturn(4L, 2L);

        assertThat(openGauge(Severity.HIGH)).isEqualTo(4.0);
        assertThat(openGauge(Severity.HIGH)).isEqualTo(2.0);
    }

    private double openGauge(Severity severity) {
        return registry.get("triage.incident.open").tag("severity", severity.name()).gauge().value();
    }

    private static FailureReceivedEvent failure() {
        return FailureReceivedEvent.of(Orchestrator.AIRFLOW, "sales_daily", "load", "run-1", 1, Instant.now(),
                "connection reset", null, "a".repeat(64), "corr-1", "ingestion-service");
    }
}
