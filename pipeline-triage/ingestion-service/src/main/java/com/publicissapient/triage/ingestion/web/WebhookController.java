package com.publicissapient.triage.ingestion.web;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import com.publicissapient.triage.ingestion.domain.WebhookAccepted;
import com.publicissapient.triage.ingestion.service.IngestionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Receives failure notifications from orchestrators. */
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final IngestionService ingestionService;

    public WebhookController(IngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @PostMapping("/{orchestrator}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('INGESTOR')")
    public WebhookAccepted receive(@PathVariable("orchestrator") String orchestrator,
            @Valid @RequestBody FailureWebhookRequest request) {
        return ingestionService.ingest(Orchestrator.fromPath(orchestrator), request);
    }
}
