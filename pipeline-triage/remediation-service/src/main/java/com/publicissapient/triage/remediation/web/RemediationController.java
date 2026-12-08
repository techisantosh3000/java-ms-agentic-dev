package com.publicissapient.triage.remediation.web;

import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.remediation.service.RemediationService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Remediation actions, approval workflow and auto-retry policy. */
@RestController
@RequestMapping("/api/v1")
public class RemediationController {

    private final RemediationService remediationService;

    public RemediationController(RemediationService remediationService) {
        this.remediationService = remediationService;
    }

    @GetMapping("/remediations")
    @PreAuthorize("hasRole('VIEWER')")
    public List<RemediationResponse> list(
            @RequestParam(required = false) ActionStatus status,
            @RequestParam(required = false) UUID incidentId) {
        return remediationService.list(status, incidentId).stream()
                .map(RemediationResponse::from)
                .toList();
    }

    @PostMapping("/remediations/{id}/approve")
    @PreAuthorize("hasRole('ENGINEER')")
    public RemediationResponse approve(@PathVariable UUID id, Authentication authentication) {
        return RemediationResponse.from(remediationService.approve(id, authentication.getName()));
    }

    @PostMapping("/remediations/{id}/reject")
    @PreAuthorize("hasRole('ENGINEER')")
    public RemediationResponse reject(
            @PathVariable UUID id,
            @Valid @RequestBody RejectRequest request,
            Authentication authentication) {
        return RemediationResponse.from(
                remediationService.reject(id, request.reason(), authentication.getName()));
    }

    @GetMapping("/remediation-policy")
    @PreAuthorize("hasRole('VIEWER')")
    public PolicyResponse getPolicy() {
        return PolicyResponse.from(remediationService.getPolicy());
    }

    @PutMapping("/remediation-policy")
    @PreAuthorize("hasRole('ADMIN')")
    public PolicyResponse updatePolicy(
            @Valid @RequestBody PolicyRequest request,
            Authentication authentication) {
        return PolicyResponse.from(remediationService.updatePolicy(
                request.autoRetryCategories(),
                request.minConfidence(),
                request.maxAttempts(),
                request.autoRetryEnabled(),
                authentication.getName()));
    }
}
