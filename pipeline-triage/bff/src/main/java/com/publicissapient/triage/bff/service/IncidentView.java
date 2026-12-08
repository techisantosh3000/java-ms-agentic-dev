package com.publicissapient.triage.bff.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * Everything the incident detail page needs.
 *
 * @param diagnosis    null when there is none yet, or when it is listed in {@code unavailable}
 * @param remediations empty when there are none, or when they are listed in {@code unavailable}
 * @param degraded     true when at least one part could not be loaded
 * @param unavailable  the parts that could not be loaded: {@code diagnosis}, {@code remediations}
 */
public record IncidentView(
        JsonNode incident,
        JsonNode diagnosis,
        JsonNode remediations,
        boolean degraded,
        List<String> unavailable) {

    public IncidentView {
        unavailable = List.copyOf(unavailable);
    }
}
