package com.publicissapient.triage.diagnosis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.RootCauseCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class RuleClassifierTest {

    private final RuleClassifier classifier = new RuleClassifier();

    @ParameterizedTest
    @CsvSource(delimiter = ';', textBlock = """
            Column customer_id not found in source table;            SCHEMA_DRIFT;        0.90
            ERROR: column "amount" does not exist;                   SCHEMA_DRIFT;        0.90
            Schema mismatch detected while writing delta table;      SCHEMA_DRIFT;        0.90
            cannot resolve 'region' given input columns: [id, name]; SCHEMA_DRIFT;        0.90
            NULL value in column order_id violates not-null;         DATA_QUALITY;        0.85
            duplicate key violates unique index;                     DATA_QUALITY;        0.85
            Expectation failed: row count above zero;                DATA_QUALITY;        0.85
            Sensor wait_for_orders timed out;                        UPSTREAM_DELAY;      0.85
            upstream dataset sales not ready;                        UPSTREAM_DELAY;      0.85
            File not found in landing zone;                          UPSTREAM_DELAY;      0.85
            Connection reset by peer;                                TRANSIENT_INFRA;     0.85
            HTTP 503 Service Unavailable;                            TRANSIENT_INFRA;     0.85
            Request was throttled by the storage account;            TRANSIENT_INFRA;     0.85
            java.lang.OutOfMemoryError: GC overhead limit exceeded;  RESOURCE_EXHAUSTION; 0.90
            write failed: No space left on device;                   RESOURCE_EXHAUSTION; 0.90
            ExecutorLostFailure: executor lost;                      RESOURCE_EXHAUSTION; 0.90
            Server returned 403 Forbidden;                           AUTH_PERMISSION;     0.90
            request was unauthorised;                                AUTH_PERMISSION;     0.90
            Permission denied for relation orders;                   AUTH_PERMISSION;     0.90
            java.lang.NullPointerException at Transform.apply;       CODE_DEFECT;         0.75
            KeyError: 'customer';                                    CODE_DEFECT;         0.75
            """)
    void classifiesKnownErrorMessages(String message, RootCauseCategory category, double confidence) {
        assertThat(classifier.classify(message)).hasValueSatisfying(match -> {
            assertThat(match.category()).isEqualTo(category);
            assertThat(match.confidence()).isEqualTo(confidence);
            assertThat(match.rulePattern()).isNotBlank();
        });
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Something odd happened", "column list was empty"})
    void unmatchedMessagesHaveNoClassification(String message) {
        assertThat(classifier.classify(message)).isEmpty();
    }

    @Test
    void firstRuleInTableOrderWins() {
        assertThat(classifier.classify("connection refused after schema mismatch"))
                .map(RuleMatch::category)
                .contains(RootCauseCategory.SCHEMA_DRIFT);
    }

    @ParameterizedTest
    @EnumSource(RootCauseCategory.class)
    void everyCategoryHasASuggestedFix(RootCauseCategory category) {
        assertThat(classifier.suggestedFixFor(category)).isNotBlank();
    }

    @Test
    void schemaDriftSuggestsUpdatingTheModel() {
        assertThat(classifier.suggestedFixFor(RootCauseCategory.SCHEMA_DRIFT)).isEqualTo(
                "Compare source schema with the target model; update the mapping/dbt model, then re-run.");
    }
}
