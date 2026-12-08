package com.publicissapient.triage.diagnosis.service;

import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.messaging.EventPublisher;
import com.publicissapient.triage.common.web.CorrelationIdFilter;
import com.publicissapient.triage.diagnosis.domain.Diagnosis;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.domain.chain.DiagnosisHandler;
import com.publicissapient.triage.diagnosis.persistence.DiagnosisRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Diagnoses incidents and announces the result once it is committed. */
@Service
@Transactional
public class DiagnosisService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisService.class);
    private static final String SOURCE = "diagnosis-service";
    private static final String TIMER = "triage.diagnosis";

    private final DiagnosisRepository diagnoses;
    private final DiagnosisHandler diagnosisChain;
    private final DiagnosisHandler rediagnosisChain;
    private final KnownFixService knownFixes;
    private final EventPublisher eventPublisher;
    private final MeterRegistry meterRegistry;

    public DiagnosisService(
            DiagnosisRepository diagnoses,
            @Qualifier("diagnosisChain") DiagnosisHandler diagnosisChain,
            @Qualifier("rediagnosisChain") DiagnosisHandler rediagnosisChain,
            KnownFixService knownFixes,
            EventPublisher eventPublisher,
            MeterRegistry meterRegistry) {
        this.diagnoses = diagnoses;
        this.diagnosisChain = diagnosisChain;
        this.rediagnosisChain = rediagnosisChain;
        this.knownFixes = knownFixes;
        this.eventPublisher = eventPublisher;
        this.meterRegistry = meterRegistry;
    }

    /** Diagnoses a new incident; an incident that already has a diagnosis is left alone. */
    public void onIncidentOpened(IncidentOpenedEvent e) {
        if (diagnoses.existsByIncidentId(e.incidentId())) {
            log.info("Incident {} is already diagnosed", e.incidentId());
            return;
        }
        var request = new DiagnosisRequest(e.incidentId(), e.fingerprint(), e.orchestrator(), e.pipelineId(),
                e.taskId(), e.errorMessage());
        var result = run(diagnosisChain, request);
        if (result.source() == DiagnosisSource.KNOWN_FIX) {
            knownFixes.recordApplication(e.fingerprint());
        }
        saveAndAnnounce(Diagnosis.of(request, e.runId(), result), e.correlationId());
    }

    /**
     * Replaces the diagnosis of an incident with a fresh one that does not consult the known fixes.
     *
     * @throws NotFoundException if the incident has no diagnosis
     */
    public void rediagnose(UUID incidentId) {
        var previous = require(incidentId);
        var request = previous.toRequest();
        var result = run(rediagnosisChain, request);
        diagnoses.delete(previous);
        // Hibernate would otherwise insert the new row first and violate the unique incident id.
        diagnoses.flush();
        saveAndAnnounce(Diagnosis.of(request, previous.getRunId(), result), CorrelationIdFilter.current());
    }

    @Transactional(readOnly = true)
    public Diagnosis get(UUID incidentId) {
        return require(incidentId);
    }

    private Diagnosis require(UUID incidentId) {
        return diagnoses.findByIncidentId(incidentId)
                .orElseThrow(() -> new NotFoundException("No diagnosis for incident " + incidentId));
    }

    private DiagnosisResult run(DiagnosisHandler chain, DiagnosisRequest request) {
        var sample = Timer.start(meterRegistry);
        var result = chain.handle(request);
        sample.stop(meterRegistry.timer(TIMER,
                "source", result.source().name(), "category", result.category().name()));
        return result;
    }

    private void saveAndAnnounce(Diagnosis diagnosis, String correlationId) {
        diagnoses.saveAndFlush(diagnosis);
        var event = IncidentDiagnosedEvent.of(
                diagnosis.getIncidentId(),
                diagnosis.getFingerprint(),
                diagnosis.getOrchestrator(),
                diagnosis.getPipelineId(),
                diagnosis.getRunId(),
                diagnosis.getCategory(),
                diagnosis.getConfidence(),
                diagnosis.getSource(),
                diagnosis.getExplanation(),
                diagnosis.getSuggestedFix(),
                correlationId,
                SOURCE);
        publishAfterCommit(event);
    }

    private void publishAfterCommit(IncidentDiagnosedEvent event) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish(event);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publish(event);
            }
        });
    }

    private void publish(IncidentDiagnosedEvent event) {
        eventPublisher.publish(Topics.INCIDENT_DIAGNOSED, event.incidentId().toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        log.error("Failed to publish event topic={} incidentId={} eventId={}",
                                Topics.INCIDENT_DIAGNOSED, event.incidentId(), event.eventId(), failure);
                    }
                });
    }
}
