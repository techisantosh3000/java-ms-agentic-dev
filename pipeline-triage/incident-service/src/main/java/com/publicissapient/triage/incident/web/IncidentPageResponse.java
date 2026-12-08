package com.publicissapient.triage.incident.web;

import java.util.List;

/** One page of incidents (OpenAPI schema {@code IncidentPage}). */
public record IncidentPageResponse(List<IncidentResponse> content, int page, int size, long totalElements) {

    public IncidentPageResponse {
        content = List.copyOf(content);
    }
}
