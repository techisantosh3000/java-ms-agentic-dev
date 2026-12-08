package com.publicissapient.triage.remediation.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Why a pending action is rejected. */
public record RejectRequest(@NotBlank @Size(min = 3, max = 500) String reason) {
}
