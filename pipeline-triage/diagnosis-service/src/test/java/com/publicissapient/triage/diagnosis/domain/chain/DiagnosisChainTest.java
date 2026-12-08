package com.publicissapient.triage.diagnosis.domain.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.diagnosis.config.DiagnosisChainConfig;
import com.publicissapient.triage.diagnosis.domain.DiagnosisRequest;
import com.publicissapient.triage.diagnosis.domain.DiagnosisResult;
import com.publicissapient.triage.diagnosis.domain.KnownFixLookup;
import com.publicissapient.triage.diagnosis.domain.KnownFixView;
import com.publicissapient.triage.diagnosis.domain.RuleClassifier;
import com.publicissapient.triage.diagnosis.llm.LlmClient;
import com.publicissapient.triage.diagnosis.llm.LlmResponseParser;
import com.publicissapient.triage.diagnosis.llm.PromptFactory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DiagnosisChainTest {

    private static final String FINGERPRINT = "a".repeat(64);

    @Mock
    private KnownFixLookup lookup;
    @Mock
    private LlmClient llm;

    private DiagnosisHandler chain;

    @BeforeEach
    void buildChain() {
        chain = new DiagnosisChainConfig().diagnosisChain(lookup, new RuleClassifier(), llm,
                new PromptFactory(), new LlmResponseParser(new ObjectMapper()));
    }

    @Test
    void knownFixShortCircuitsTheChain() {
        when(lookup.find(FINGERPRINT)).thenReturn(Optional.of(
                new KnownFixView(RootCauseCategory.AUTH_PERMISSION, "Rotate the key")));

        var result = chain.handle(request("schema mismatch"));

        assertThat(result).isEqualTo(new DiagnosisResult(RootCauseCategory.AUTH_PERMISSION, 0.95,
                DiagnosisSource.KNOWN_FIX, "Matched a known fix for this failure fingerprint", "Rotate the key",
                null));
        verifyNoInteractions(llm);
    }

    @Test
    void ruleMatchSkipsTheLlm() {
        when(lookup.find(FINGERPRINT)).thenReturn(Optional.empty());

        var result = chain.handle(request("schema mismatch"));

        assertThat(result.source()).isEqualTo(DiagnosisSource.RULE);
        assertThat(result.category()).isEqualTo(RootCauseCategory.SCHEMA_DRIFT);
        assertThat(result.confidence()).isEqualTo(0.90);
        assertThat(result.suggestedFix()).startsWith("Compare source schema");
        verifyNoInteractions(llm);
    }

    @Test
    void llmIsUsedWhenNoRuleMatches() {
        when(lookup.find(FINGERPRINT)).thenReturn(Optional.empty());
        when(llm.complete(anyString(), anyString())).thenReturn("""
                {"category":"CODE_DEFECT","confidence":0.6,"explanation":"bad join","suggestedFix":"fix join"}""");

        var result = chain.handle(request("Something odd happened"));

        assertThat(result.source()).isEqualTo(DiagnosisSource.LLM);
        assertThat(result.category()).isEqualTo(RootCauseCategory.CODE_DEFECT);
        assertThat(result.confidence()).isEqualTo(0.6);
        assertThat(result.explanation()).isEqualTo("bad join");
        assertThat(result.suggestedFix()).isEqualTo("fix join");
        assertThat(result.llmLatencyMs()).isNotNull().isNotNegative();
    }

    @Test
    void llmFailureFallsBack() {
        when(lookup.find(FINGERPRINT)).thenReturn(Optional.empty());
        when(llm.complete(anyString(), anyString())).thenThrow(new IllegalStateException("circuit open"));

        assertFallback(chain.handle(request("Something odd happened")));
    }

    @Test
    void invalidLlmOutputFallsBack() {
        when(lookup.find(FINGERPRINT)).thenReturn(Optional.empty());
        when(llm.complete(anyString(), anyString())).thenReturn("I think the database is down");

        assertFallback(chain.handle(request("Something odd happened")));
    }

    @Test
    void chainWithoutAFinalAnswerIsRejected() {
        when(lookup.find(FINGERPRINT)).thenReturn(Optional.empty());
        var unterminated = new KnownFixHandler(lookup);
        var request = request("boom");

        assertThatThrownBy(() -> unterminated.handle(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KnownFixHandler");
    }

    private static void assertFallback(DiagnosisResult result) {
        assertThat(result).isEqualTo(new DiagnosisResult(RootCauseCategory.UNKNOWN, 0.0, DiagnosisSource.FALLBACK,
                "Could not classify automatically", "Investigate the logs manually", null));
    }

    private static DiagnosisRequest request(String errorMessage) {
        return new DiagnosisRequest(UUID.randomUUID(), FINGERPRINT, Orchestrator.AIRFLOW, "orders", "load",
                errorMessage);
    }
}
