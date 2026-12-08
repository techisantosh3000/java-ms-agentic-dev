package com.publicissapient.triage.ingestion.domain;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Body of the failure webhook, matching the OpenAPI {@code FailureWebhook} schema. */
public record FailureWebhookRequest(
        @NotBlank @Size(max = 200) String pipelineId,
        @NotBlank @Size(max = 200) String taskId,
        @NotBlank @Size(max = 250) String runId,
        @NotNull Instant failedAt,
        @NotBlank @Size(max = 65536) String errorMessage,
        String logUrl,
        @Min(1) Integer attempt,
        Map<String, String> attributes) {

    public FailureWebhookRequest {
        attempt = attempt == null ? Integer.valueOf(1) : attempt;
        // Not Map.copyOf: a JSON payload may carry null attribute values.
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }
}
