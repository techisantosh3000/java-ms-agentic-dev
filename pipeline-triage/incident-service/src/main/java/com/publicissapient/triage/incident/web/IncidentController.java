package com.publicissapient.triage.incident.web;

import com.publicissapient.triage.incident.domain.IncidentStatus;
import com.publicissapient.triage.incident.service.IncidentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Incident queries and manual lifecycle commands. */
@RestController
@RequestMapping("/api/v1/incidents")
public class IncidentController {

    static final int MAX_PAGE_SIZE = 100;

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    /** Newest first; {@code size} is clamped to [1, 100]. */
    @GetMapping
    @PreAuthorize("hasRole('VIEWER')")
    public IncidentPageResponse list(
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) String pipelineId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") int size) {
        var clamped = Math.clamp(size, 1, MAX_PAGE_SIZE);
        var pageable = PageRequest.of(page, clamped, Sort.by(Sort.Direction.DESC, "openedAt"));
        var blankToNull = pipelineId == null || pipelineId.isBlank() ? null : pipelineId;
        return IncidentMapper.toPage(incidentService.search(status, blankToNull, pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('VIEWER')")
    public IncidentDetailResponse get(@PathVariable UUID id) {
        return IncidentMapper.toDetail(incidentService.get(id));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasRole('ENGINEER')")
    public IncidentResponse resolve(
            @PathVariable UUID id, @Valid @RequestBody ResolveRequest request, Authentication authentication) {
        var incident = incidentService.resolve(
                id,
                request.resolution(),
                request.saveAsKnownFix(),
                request.confirmedCategory(),
                authentication.getName());
        return IncidentMapper.toResponse(incident);
    }

    @PostMapping("/{id}/dismiss")
    @PreAuthorize("hasRole('ADMIN')")
    public IncidentResponse dismiss(
            @PathVariable UUID id, @Valid @RequestBody DismissRequest request, Authentication authentication) {
        return IncidentMapper.toResponse(incidentService.dismiss(id, request.reason(), authentication.getName()));
    }
}
