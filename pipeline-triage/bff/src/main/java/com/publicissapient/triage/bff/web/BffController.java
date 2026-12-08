package com.publicissapient.triage.bff.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.publicissapient.triage.bff.client.GatewayClient;
import com.publicissapient.triage.bff.service.IncidentView;
import com.publicissapient.triage.bff.service.IncidentViewService;
import com.publicissapient.triage.common.audit.AuditLogger;
import com.publicissapient.triage.common.event.Orchestrator;
import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The API of the browser UI. The services behind the gateway enforce the same roles again. */
@RestController
@RequestMapping("/bff")
public class BffController {

    private final GatewayClient gateway;
    private final IncidentViewService views;

    public BffController(GatewayClient gateway, IncidentViewService views) {
        this.gateway = gateway;
        this.views = views;
    }

    @GetMapping("/incidents")
    @PreAuthorize("hasRole('VIEWER')")
    public JsonNode list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String pipelineId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var query = new LinkedHashMap<String, Object>();
        query.put("status", status);
        query.put("pipelineId", pipelineId);
        query.put("page", Math.max(page, 0));
        query.put("size", Math.clamp(size, 1, 100));
        return gateway.get("incidents", "/api/v1/incidents", query);
    }

    @GetMapping("/incidents/{id}/view")
    @PreAuthorize("hasRole('VIEWER')")
    public IncidentView view(@PathVariable UUID id) {
        var view = views.view(id);
        AuditLogger.record("incident.view", "incident/" + id, view.degraded() ? "degraded" : "success");
        return view;
    }

    @PostMapping("/remediations/{id}/approve")
    @PreAuthorize("hasRole('ENGINEER')")
    public JsonNode approve(@PathVariable UUID id) {
        var result = gateway.post("remediations", "/api/v1/remediations/{id}/approve", null, id);
        AuditLogger.record("remediation.approve", "remediation/" + id, "success");
        return result;
    }

    @PostMapping("/remediations/{id}/reject")
    @PreAuthorize("hasRole('ENGINEER')")
    public JsonNode reject(@PathVariable UUID id, @Valid @RequestBody RejectRequest request) {
        var result = gateway.post("remediations", "/api/v1/remediations/{id}/reject", request, id);
        AuditLogger.record("remediation.reject", "remediation/" + id, "success");
        return result;
    }

    /** The ingestion service also requires the INGESTOR role from the same token. */
    @PostMapping("/failures/{orchestrator}")
    @PreAuthorize("hasRole('ENGINEER')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JsonNode ingest(@PathVariable String orchestrator, @Valid @RequestBody FailureRequest request) {
        var name = parse(orchestrator).value();
        var result = gateway.post("ingestion", "/api/v1/webhooks/{orchestrator}", request, name);
        AuditLogger.record("failure.ingest", "webhooks/" + name, "success");
        return result;
    }

    private static Orchestrator parse(String orchestrator) {
        try {
            return Orchestrator.fromPath(orchestrator);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown orchestrator");
        }
    }
}
