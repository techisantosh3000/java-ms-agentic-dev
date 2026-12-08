package com.publicissapient.triage.diagnosis.web;

import com.publicissapient.triage.diagnosis.service.DiagnosisService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Diagnosis query and forced re-diagnosis. */
@RestController
@RequestMapping("/api/v1/diagnoses/{incidentId}")
public class DiagnosisController {

    private final DiagnosisService diagnosisService;

    public DiagnosisController(DiagnosisService diagnosisService) {
        this.diagnosisService = diagnosisService;
    }

    @GetMapping
    @PreAuthorize("hasRole('VIEWER')")
    public DiagnosisResponse get(@PathVariable UUID incidentId) {
        return DiagnosisResponse.from(diagnosisService.get(incidentId));
    }

    @PostMapping("/rediagnose")
    @PreAuthorize("hasRole('ENGINEER')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void rediagnose(@PathVariable UUID incidentId) {
        diagnosisService.rediagnose(incidentId);
    }
}
