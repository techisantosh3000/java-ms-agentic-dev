package com.publicissapient.triage.diagnosis.archive;

import com.publicissapient.triage.common.exception.NotFoundException;
import com.publicissapient.triage.common.security.TenantContext;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LogAttachmentController {

    public record LogDownload(URI url, Instant expiresAt) {
    }

    private final LogArchive archive;
    private final LogArchiveProperties settings;

    public LogAttachmentController(LogArchive archive, LogArchiveProperties settings) {
        this.archive = archive;
        this.settings = settings;
    }

    /** The key is built from the caller's tenant, so another tenant's attachment cannot be addressed. */
    @GetMapping("/api/v1/diagnoses/{incidentId}/log-url")
    @PreAuthorize("hasRole('ENGINEER')")
    public LogDownload logUrl(@PathVariable UUID incidentId) {
        var expiresAt = Instant.now().plus(settings.urlTtl());
        return TenantContext.current()
                .flatMap(tenant -> archive.downloadUrl(
                        LogArchive.incidentLogKey(tenant, incidentId), settings.urlTtl()))
                .map(url -> new LogDownload(url, expiresAt))
                .orElseThrow(() -> new NotFoundException("No archived log for incident " + incidentId));
    }
}
