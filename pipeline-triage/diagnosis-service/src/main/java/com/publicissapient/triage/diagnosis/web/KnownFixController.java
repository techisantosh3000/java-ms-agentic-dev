package com.publicissapient.triage.diagnosis.web;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.service.KnownFixService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The known-fix knowledge base. */
@RestController
@RequestMapping("/api/v1/known-fixes")
public class KnownFixController {

    private static final Pattern FINGERPRINT = Pattern.compile("^[a-f0-9]{64}$");

    private final KnownFixService knownFixService;

    public KnownFixController(KnownFixService knownFixService) {
        this.knownFixService = knownFixService;
    }

    @GetMapping
    @PreAuthorize("hasRole('VIEWER')")
    public List<KnownFixResponse> list(@RequestParam(required = false) RootCauseCategory category) {
        return knownFixService.list(category).stream().map(KnownFixResponse::from).toList();
    }

    @PutMapping("/{fingerprint}")
    @PreAuthorize("hasRole('ADMIN')")
    public KnownFixResponse upsert(
            @PathVariable String fingerprint, @Valid @RequestBody KnownFixRequest request) {
        if (!FINGERPRINT.matcher(fingerprint).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "fingerprint must be 64 lowercase hexadecimal characters");
        }
        return KnownFixResponse.from(knownFixService.upsert(fingerprint, request.category(), request.fix()));
    }
}
