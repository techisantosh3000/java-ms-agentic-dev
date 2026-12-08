package com.publicissapient.triage.ingestion.domain.parser;

import com.publicissapient.triage.ingestion.domain.FailureWebhookRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class ParserFixtures {

    static final Instant FAILED_AT = Instant.parse("2026-11-26T02:14:05Z");

    private ParserFixtures() {
    }

    static ParserRegistry registry() {
        return new ParserRegistry(List.of(
                new AirflowParser(), new AdfParser(), new DatabricksParser(), new GenericParser()));
    }

    static FailureWebhookRequest request(Map<String, String> attributes) {
        return new FailureWebhookRequest("sales_daily_load", "load_orders", "run-1", FAILED_AT,
                "AnalysisException: boom", "https://logs.example.com/1", 2, attributes);
    }
}
