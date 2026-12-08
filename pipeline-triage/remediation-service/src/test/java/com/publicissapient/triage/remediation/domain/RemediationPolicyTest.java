package com.publicissapient.triage.remediation.domain;

import static com.publicissapient.triage.common.event.RootCauseCategory.RESOURCE_EXHAUSTION;
import static com.publicissapient.triage.common.event.RootCauseCategory.SCHEMA_DRIFT;
import static com.publicissapient.triage.common.event.RootCauseCategory.TRANSIENT_INFRA;
import static com.publicissapient.triage.common.event.RootCauseCategory.UPSTREAM_DELAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.common.event.RootCauseCategory;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class RemediationPolicyTest {

    private final RemediationPolicy policy = RemediationPolicy.defaults();

    @Test
    void defaultsMatchTheDocumentedPolicy() {
        assertThat(policy.getId()).isEqualTo(RemediationPolicy.SINGLETON_ID);
        assertThat(policy.getAutoRetryCategories()).containsExactlyInAnyOrder(TRANSIENT_INFRA, UPSTREAM_DELAY);
        assertThat(policy.getMinConfidence()).isEqualTo(0.80);
        assertThat(policy.getMaxAttempts()).isEqualTo(3);
        assertThat(policy.isAutoRetryEnabled()).isTrue();
    }

    @Test
    void allowsAnEligibleCategoryAtTheConfidenceAndAttemptLimits() {
        assertThat(policy.allowsAutoRetry(TRANSIENT_INFRA, 0.80, 3)).isTrue();
        assertThat(policy.allowsAutoRetry(UPSTREAM_DELAY, 1.0, 1)).isTrue();
    }

    @Test
    void refusesConfidenceBelowTheMinimum() {
        assertThat(policy.allowsAutoRetry(TRANSIENT_INFRA, 0.7999, 1)).isFalse();
    }

    @Test
    void refusesAnAttemptBeyondTheMaximum() {
        assertThat(policy.allowsAutoRetry(TRANSIENT_INFRA, 0.95, 4)).isFalse();
    }

    @Test
    void refusesACategoryThatIsNotConfigured() {
        assertThat(policy.allowsAutoRetry(RESOURCE_EXHAUSTION, 0.95, 1)).isFalse();
        assertThat(policy.allowsAutoRetry(SCHEMA_DRIFT, 0.95, 1)).isFalse();
    }

    @Test
    void refusesEverythingWhenDisabled() {
        var disabled = new RemediationPolicy(Set.of(TRANSIENT_INFRA), 0.8, 3, false);

        assertThat(disabled.allowsAutoRetry(TRANSIENT_INFRA, 1.0, 1)).isFalse();
    }

    @Test
    void updateReplacesAllSettings() {
        policy.update(Set.of(RESOURCE_EXHAUSTION), 0.9, 5, false);

        assertThat(policy.getAutoRetryCategories()).containsExactly(RESOURCE_EXHAUSTION);
        assertThat(policy.getMinConfidence()).isEqualTo(0.9);
        assertThat(policy.getMaxAttempts()).isEqualTo(5);
        assertThat(policy.isAutoRetryEnabled()).isFalse();
    }

    @Test
    void anEmptyCategorySetAllowsNothing() {
        policy.update(Set.of(), 0.8, 3, true);

        assertThat(policy.getAutoRetryCategories()).isEmpty();
        assertThat(policy.allowsAutoRetry(TRANSIENT_INFRA, 1.0, 1)).isFalse();
    }

    @Test
    void exposedCategoriesCannotBeModified() {
        assertThatThrownBy(() -> policy.getAutoRetryCategories().add(SCHEMA_DRIFT))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @EnumSource(value = RootCauseCategory.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"TRANSIENT_INFRA", "UPSTREAM_DELAY", "RESOURCE_EXHAUSTION"})
    void rejectsCategoriesThatARetryCannotFix(RootCauseCategory category) {
        assertThatThrownBy(() -> new RemediationPolicy(Set.of(TRANSIENT_INFRA, category), 0.8, 3, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(category.name());
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.49, 1.01, Double.NaN})
    void rejectsAMinimumConfidenceOutOfRange(double minConfidence) {
        assertThatThrownBy(() -> policy.update(Set.of(TRANSIENT_INFRA), minConfidence, 3, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 6})
    void rejectsMaxAttemptsOutOfRange(int maxAttempts) {
        assertThatThrownBy(() -> policy.update(Set.of(TRANSIENT_INFRA), 0.8, maxAttempts, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingCategories() {
        assertThatThrownBy(() -> policy.update(null, 0.8, 3, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRejectedUpdateChangesNothing() {
        assertThatThrownBy(() -> policy.update(Set.of(RESOURCE_EXHAUSTION), 0.9, 99, false))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(policy.getAutoRetryCategories()).containsExactlyInAnyOrder(TRANSIENT_INFRA, UPSTREAM_DELAY);
        assertThat(policy.getMinConfidence()).isEqualTo(0.80);
        assertThat(policy.isAutoRetryEnabled()).isTrue();
    }
}
