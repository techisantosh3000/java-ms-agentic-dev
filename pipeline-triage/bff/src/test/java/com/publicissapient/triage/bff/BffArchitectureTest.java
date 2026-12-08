package com.publicissapient.triage.bff;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class BffArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("bff");
    }
}
