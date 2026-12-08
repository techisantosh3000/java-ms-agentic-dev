package com.publicissapient.triage.ingestion;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class IngestionArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("ingestion");
    }
}
