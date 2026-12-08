package com.publicissapient.triage.ingestion;

import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builders for ingestion test input: start from a valid webhook and change the one field under test. */
public final class TestData {

    private TestData() {
    }

    public static Webhook webhook() {
        return new Webhook();
    }

    public static final class Webhook {

        private final Map<String, Object> fields = new LinkedHashMap<>(Map.of(
                "pipelineId", "sales_daily_load",
                "taskId", "load",
                "runId", "run-1",
                "failedAt", "2026-01-01T00:00:00Z",
                "errorMessage", "Connection timed out"));

        public Webhook with(String field, Object value) {
            fields.put(field, value);
            return this;
        }

        public Map<String, Object> fields() {
            return fields;
        }

        public FailureWebhookRequest request() {
            var failedAt = (String) fields.get("failedAt");
            return new FailureWebhookRequest((String) fields.get("pipelineId"), (String) fields.get("taskId"),
                    (String) fields.get("runId"), failedAt == null ? null : Instant.parse(failedAt),
                    (String) fields.get("errorMessage"), (String) fields.get("logUrl"),
                    (Integer) fields.get("attempt"), null);
        }
    }
}
