package com.publicissapient.triage.ingestion.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Instant;
import java.util.HashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class FailureWebhookRequestTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeFactory() {
        factory.close();
    }

    @Test
    void defaultsAttemptToOneAndAttributesToEmpty() {
        var request = new FailureWebhookRequest("p", "t", "r", Instant.EPOCH, "e", null, null, null);

        assertThat(request.attempt()).isEqualTo(1);
        assertThat(request.attributes()).isEmpty();
        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void acceptsNullAttributeValues() {
        var attributes = new HashMap<String, String>();
        attributes.put("owner", null);

        var request = new FailureWebhookRequest("p", "t", "r", Instant.EPOCH, "e", null, 1, attributes);

        assertThat(request.attributes()).containsKey("owner");
    }

    @Test
    void reportsEveryMissingOrInvalidField() {
        var request = new FailureWebhookRequest(" ", "", null, null, " ", null, 0, null);

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsOnly("pipelineId", "taskId", "runId", "failedAt", "errorMessage", "attempt");
    }

    @Test
    void rejectsValuesLongerThanTheSpecAllows() {
        var request = new FailureWebhookRequest("p".repeat(201), "t".repeat(201), "r".repeat(251),
                Instant.EPOCH, "e".repeat(65537), null, 1, null);

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactlyInAnyOrder("pipelineId", "taskId", "runId", "errorMessage");
    }
}
