package com.publicissapient.triage.bff.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** The fields of the ingest form; same names and limits as the ingestion webhook. */
public record FailureRequest(
        @NotBlank @Size(max = 200) String pipelineId,
        @NotBlank @Size(max = 200) String taskId,
        @NotBlank @Size(max = 250) String runId,
        @NotNull Instant failedAt,
        @NotBlank @Size(max = 65536) String errorMessage) {
}
