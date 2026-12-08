package com.publicissapient.triage.remediation;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class RemediationArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("remediation");
    }
}
