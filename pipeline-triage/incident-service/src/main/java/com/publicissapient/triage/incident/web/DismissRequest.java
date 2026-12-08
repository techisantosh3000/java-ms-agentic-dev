package com.publicissapient.triage.incident.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Reason for dismissing an incident. */
public record DismissRequest(@NotBlank @Size(min = 3, max = 500) String reason) {
}
