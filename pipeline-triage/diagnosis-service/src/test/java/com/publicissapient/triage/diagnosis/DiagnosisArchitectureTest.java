package com.publicissapient.triage.diagnosis;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class DiagnosisArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("diagnosis");
    }
}
