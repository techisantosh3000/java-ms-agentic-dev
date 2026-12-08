package com.publicissapient.triage.remediation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.remediation.TestData;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Boundaries of the auto-retry policy: nothing unsafe may run without approval. */
class RemediationPolicyEdgeTest {

    @ParameterizedTest
    @ValueSource(doubles = {-1, 0, 0.49999, 1.00001, Double.NaN, Double.POSITIVE_INFINITY})
    void confidenceOutsideTheRangeIsRejected(double confidence) {
        assertThatThrownBy(() -> TestData.policy().minConfidence(confidence).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, 0, 6, Integer.MAX_VALUE})
    void attemptsOutsideTheRangeAreRejected(int attempts) {
        assertThatThrownBy(() -> TestData.policy().maxAttempts(attempts).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(value = RootCauseCategory.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"TRANSIENT_INFRA", "UPSTREAM_DELAY", "RESOURCE_EXHAUSTION"})
    void unsafeCategoriesCanNeverBeAutoRetried(RootCauseCategory category) {
        assertThatThrownBy(() -> TestData.policy().categories(Set.of(category)).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(TestData.policy().build().allowsAutoRetry(category, 1.0, 1)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"0.80,3,true", "0.7999,1,false", "1.0,4,false", "0.0,1,false"})
    void retriesOnlyWithinConfidenceAndAttemptLimits(double confidence, int attempt, boolean allowed) {
        assertThat(TestData.policy().build()
                .allowsAutoRetry(RootCauseCategory.TRANSIENT_INFRA, confidence, attempt)).isEqualTo(allowed);
    }

    @Test
    void aDisabledPolicyNeverRetries() {
        assertThat(TestData.policy().enabled(false).build()
                .allowsAutoRetry(RootCauseCategory.TRANSIENT_INFRA, 1.0, 1)).isFalse();
    }
}
