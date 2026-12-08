package com.publicissapient.triage.gateway;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class GatewayArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("gateway");
    }
}
