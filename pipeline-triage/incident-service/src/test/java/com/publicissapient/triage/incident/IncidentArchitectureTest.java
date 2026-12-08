package com.publicissapient.triage.incident;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class IncidentArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("incident");
    }
}
