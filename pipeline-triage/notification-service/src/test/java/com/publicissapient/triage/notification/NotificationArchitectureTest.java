package com.publicissapient.triage.notification;

import com.publicissapient.triage.arch.ArchitectureRules;
import org.junit.jupiter.api.Test;

/** Rules, and the one allowed exception (CorrelationIdFilter) with its reason: {@link ArchitectureRules}. */
class NotificationArchitectureTest {

    @Test
    void followsTheArchitectureRules() {
        ArchitectureRules.check("notification");
    }
}
