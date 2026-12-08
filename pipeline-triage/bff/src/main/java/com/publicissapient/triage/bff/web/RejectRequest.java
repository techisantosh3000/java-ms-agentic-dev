package com.publicissapient.triage.bff.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RejectRequest(@NotBlank @Size(min = 3, max = 500) String reason) {
}
