package com.publicissapient.triage.diagnosis.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.KnownFixLookup;
import com.publicissapient.triage.diagnosis.domain.KnownFixView;
import com.publicissapient.triage.diagnosis.domain.chain.DiagnosisHandler;
import com.publicissapient.triage.diagnosis.llm.LlmClient;
import com.publicissapient.triage.diagnosis.llm.LlmResponseParser;
import com.publicissapient.triage.diagnosis.llm.PromptFactory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class DiagnosisChainConfigTest {

    private static final DiagnosisRequest REQUEST = new DiagnosisRequest(UUID.randomUUID(), "f".repeat(64),
            Orchestrator.AIRFLOW, "sales_daily", "load", "something odd happened");

    @Test
    void onlyTheFirstDiagnosisConsultsKnownFixes() {
        KnownFixLookup lookup = fingerprint ->
                Optional.of(new KnownFixView(RootCauseCategory.CODE_DEFECT, "Patch the job"));
        LlmClient llm = (system, user) -> """
                {"category":"DATA_QUALITY","confidence":0.7,"explanation":"e","suggestedFix":"f"}""";

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(KnownFixLookup.class, () -> lookup);
            context.registerBean(LlmClient.class, () -> llm);
            context.registerBean(ObjectMapper.class, () -> new ObjectMapper());
            context.registerBean(PromptFactory.class);
            context.registerBean(LlmResponseParser.class);
            context.register(DiagnosisChainConfig.class);
            context.refresh();

            var first = context.getBean("diagnosisChain", DiagnosisHandler.class).handle(REQUEST);
            var forced = context.getBean("rediagnosisChain", DiagnosisHandler.class).handle(REQUEST);

            assertThat(first.source()).isEqualTo(DiagnosisSource.KNOWN_FIX);
            assertThat(forced.source()).isEqualTo(DiagnosisSource.LLM);
        }
    }
}
