package com.publicissapient.triage.remediation;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.remediation.domain.RemediationPolicy;
import java.util.EnumSet;
import java.util.Set;

/** Builders for remediation test objects. */
public final class TestData {

    private TestData() {
    }

    public static Policy policy() {
        return new Policy();
    }

    public static final class Policy {

        private Set<RootCauseCategory> categories = EnumSet.of(RootCauseCategory.TRANSIENT_INFRA);
        private double minConfidence = 0.8;
        private int maxAttempts = 3;
        private boolean enabled = true;

        public Policy categories(Set<RootCauseCategory> value) {
            categories = value;
            return this;
        }

        public Policy minConfidence(double value) {
            minConfidence = value;
            return this;
        }

        public Policy maxAttempts(int value) {
            maxAttempts = value;
            return this;
        }

        public Policy enabled(boolean value) {
            enabled = value;
            return this;
        }

        public RemediationPolicy build() {
            return new RemediationPolicy(categories, minConfidence, maxAttempts, enabled);
        }
    }
}
