package com.publicissapient.triage.incident.service;

import com.publicissapient.triage.common.security.TenantContext;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Component;

/** Business metrics of the incident lifecycle. */
@Component
public final class IncidentMetrics {

    static final String TIME_TO_DIAGNOSE = "triage.incident.time.to.diagnose";
    static final String OPEN_INCIDENTS = "triage.incident.open";

    /** An incident counts as open until it is resolved or dismissed. */
    private static final List<IncidentStatus> ACTIVE = Arrays.stream(IncidentStatus.values())
            .filter(status -> !status.isTerminal())
            .toList();

    private final Timer timeToDiagnose;

    public IncidentMetrics(MeterRegistry registry, IncidentRepository incidents) {
        this.timeToDiagnose = Timer.builder(TIME_TO_DIAGNOSE)
                .description("Time from opening an incident to its diagnosis")
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(10))
                .maximumExpectedValue(Duration.ofHours(1))
                .register(registry);
        // Counted in the database on every scrape, so each replica reports the same platform-wide value.
        for (var severity : Severity.values()) {
            Gauge.builder(OPEN_INCIDENTS, incidents,
                            repository -> TenantContext.asSystem(
                                    () -> repository.countByStatusInAndSeverity(ACTIVE, severity)))
                    .description("Incidents that are neither resolved nor dismissed")
                    .tag("severity", severity.name())
                    .register(registry);
        }
    }

    /** Records how long a diagnosed incident waited for its diagnosis. */
    public void recordDiagnosed(Incident incident) {
        timeToDiagnose.record(Duration.between(incident.getOpenedAt(), incident.getDiagnosedAt()));
    }
}
