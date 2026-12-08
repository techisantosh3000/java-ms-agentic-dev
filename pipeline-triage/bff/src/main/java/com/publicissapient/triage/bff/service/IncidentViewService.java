package com.publicissapient.triage.bff.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.bff.client.DownstreamException;
import com.publicissapient.triage.bff.client.GatewayClient;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Combines incident, diagnosis and remediations. The incident is required; the other two may degrade. */
@Service
public class IncidentViewService {

    private static final Logger LOG = LoggerFactory.getLogger(IncidentViewService.class);

    private final GatewayClient gateway;
    private final ObjectMapper json;

    public IncidentViewService(GatewayClient gateway, ObjectMapper json) {
        this.gateway = gateway;
        this.json = json;
    }

    public IncidentView view(UUID incidentId) {
        var incident = gateway.get("incidents", "/api/v1/incidents/{id}", Map.of(), incidentId);
        var unavailable = new ArrayList<String>();

        JsonNode diagnosis = null;
        try {
            diagnosis = gateway.get("diagnoses", "/api/v1/diagnoses/{id}", Map.of(), incidentId);
        } catch (DownstreamException e) {
            // 404 means "not diagnosed yet", which is a normal state.
            if (e.status().value() != HttpStatus.NOT_FOUND.value()) {
                degrade(e, "diagnosis", unavailable);
            }
        }

        JsonNode remediations = json.createArrayNode();
        try {
            remediations = gateway.get("remediations", "/api/v1/remediations",
                    Map.of("incidentId", incidentId));
        } catch (DownstreamException e) {
            degrade(e, "remediations", unavailable);
        }

        return new IncidentView(incident, diagnosis, remediations, !unavailable.isEmpty(), unavailable);
    }

    private static void degrade(DownstreamException e, String part, ArrayList<String> unavailable) {
        if (!e.unavailable()) {
            throw e;
        }
        LOG.warn("Incident view degraded: {} unavailable (HTTP {})", part, e.status().value());
        unavailable.add(part);
    }
}
