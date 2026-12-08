package com.publicissapient.triage.diagnosis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.TestData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RuleClassifierEdgeTest {

    private final RuleClassifier classifier = new RuleClassifier();

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\n\t", "%s {} ${jndi:x}", "unicode é中"})
    void unusableMessagesAreLeftUnclassified(String message) {
        assertThat(classifier.classify(TestData.opened(message).errorMessage())).isEmpty();
    }

    @Test
    void aKnownPatternAtTheEndOfAVeryLongMessageIsStillFound() {
        var event = TestData.opened("x ".repeat(5000) + "Connection reset by peer");

        assertThat(classifier.classify(event.errorMessage()))
                .map(RuleMatch::category)
                .contains(RootCauseCategory.TRANSIENT_INFRA);
    }
}
