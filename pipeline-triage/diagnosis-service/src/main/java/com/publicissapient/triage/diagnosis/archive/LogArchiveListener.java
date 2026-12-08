package com.publicissapient.triage.diagnosis.archive;

import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.common.security.TenantContext;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Archives the (already redacted) failure log of each new incident. It has its own consumer group so that the object
 * store never delays a diagnosis; storing the same key twice is harmless. When the store fails, the exception leaves
 * the listener: the shared error handler retries and then publishes the record to the dead-letter topic.
 */
@Component
public class LogArchiveListener {

    private final EventJson eventJson;
    private final LogArchive archive;

    public LogArchiveListener(EventJson eventJson, LogArchive archive) {
        this.eventJson = eventJson;
        this.archive = archive;
    }

    @KafkaListener(topics = Topics.INCIDENT_OPENED, groupId = "diagnosis-service-log-archive")
    public void onIncidentOpened(String payload) {
        var event = eventJson.read(payload, IncidentOpenedEvent.class);
        TenantContext.current().ifPresent(tenant -> archive.store(
                LogArchive.incidentLogKey(tenant, event.incidentId()), event.errorMessage()));
    }
}
