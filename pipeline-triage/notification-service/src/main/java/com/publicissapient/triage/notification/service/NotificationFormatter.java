package com.publicissapient.triage.notification.service;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.IncidentResolvedEvent;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.notification.domain.Notification;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Turns domain events into human-readable messages. Absent optional fields are left out. */
@Component
public final class NotificationFormatter {

    /** Keeps a message readable in a chat window; the full text stays with the incident. */
    static final int MAX_FIELD_LENGTH = 1000;

    public Notification format(IncidentOpenedEvent e) {
        var severity = e.severity() == null ? "" : " [" + e.severity() + "]";
        var lines = new ArrayList<String>();
        add(lines, "Incident", e.incidentId());
        add(lines, "Orchestrator", e.orchestrator() == null ? null : e.orchestrator().value());
        add(lines, "Pipeline", e.pipelineId());
        add(lines, "Task", e.taskId());
        add(lines, "Run", e.runId());
        add(lines, "Error", e.errorMessage());
        return new Notification(e.incidentId(), e.eventType(),
                "Incident opened: " + e.pipelineId() + " / " + e.taskId() + severity,
                body(lines), e.severity());
    }

    public Notification format(IncidentDiagnosedEvent e) {
        var subject = e.pipelineId() == null ? "incident " + e.incidentId() : e.pipelineId();
        var lines = new ArrayList<String>();
        add(lines, "Incident", e.incidentId());
        add(lines, "Run", e.runId());
        add(lines, "Category", e.category());
        add(lines, "Confidence", Math.round(e.confidence() * 100) + "%");
        add(lines, "Diagnosed by", e.diagnosisSource());
        add(lines, "Explanation", e.explanation());
        add(lines, "Suggested fix", e.suggestedFix());
        return new Notification(e.incidentId(), e.eventType(),
                "Incident diagnosed: " + subject, body(lines), null);
    }

    public Notification format(RemediationEvent e) {
        var title = e.status() == ActionStatus.PENDING_APPROVAL
                ? "Approval needed: remediation for incident " + e.incidentId()
                : "Remediation " + e.status() + ": incident " + e.incidentId();
        var lines = new ArrayList<String>();
        add(lines, "Incident", e.incidentId());
        add(lines, "Action", e.actionId());
        add(lines, "Type", e.actionType());
        add(lines, "Status", e.status());
        add(lines, "Attempt", e.attempt());
        add(lines, "Suggested fix", e.suggestedFix());
        add(lines, "Reason", e.reason());
        return new Notification(e.incidentId(), e.eventType(), title, body(lines), null);
    }

    public Notification format(IncidentResolvedEvent e) {
        var lines = new ArrayList<String>();
        add(lines, "Incident", e.incidentId());
        add(lines, "Resolved by", e.resolvedBy());
        add(lines, "Category", e.category());
        add(lines, "Resolution", e.resolution());
        add(lines, "Saved as known fix", e.saveAsKnownFix() ? "yes" : "no");
        return new Notification(e.incidentId(), e.eventType(),
                "Incident resolved: " + e.incidentId(), body(lines), null);
    }

    private static void add(List<String> lines, String label, Object value) {
        if (value == null || value.toString().isBlank()) {
            return;
        }
        var text = value.toString().strip();
        if (text.length() > MAX_FIELD_LENGTH) {
            text = text.substring(0, MAX_FIELD_LENGTH) + "…";
        }
        lines.add(label + ": " + text);
    }

    private static String body(List<String> lines) {
        return String.join("\n", lines);
    }
}
