package com.publicissapient.triage.diagnosis.config;

import com.publicissapient.triage.diagnosis.domain.KnownFixLookup;
import com.publicissapient.triage.diagnosis.domain.RuleClassifier;
import com.publicissapient.triage.diagnosis.domain.chain.DiagnosisHandler;
import com.publicissapient.triage.diagnosis.domain.chain.FallbackHandler;
import com.publicissapient.triage.diagnosis.domain.chain.KnownFixHandler;
import com.publicissapient.triage.diagnosis.domain.chain.LlmHandler;
import com.publicissapient.triage.diagnosis.domain.chain.RuleBasedHandler;
import com.publicissapient.triage.diagnosis.llm.LlmClient;
import com.publicissapient.triage.diagnosis.llm.LlmResponseParser;
import com.publicissapient.triage.diagnosis.llm.PromptFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Assembles the diagnosis chain: known fix, then rules, then LLM, then fallback. */
@Configuration
public class DiagnosisChainConfig {

    @Bean
    public RuleClassifier ruleClassifier() {
        return new RuleClassifier();
    }

    /** Returns the head of the chain. */
    @Bean
    public DiagnosisHandler diagnosisChain(KnownFixLookup lookup, RuleClassifier classifier, LlmClient client,
            PromptFactory prompts, LlmResponseParser parser) {
        var head = new KnownFixHandler(lookup);
        head.setNext(rediagnosisChain(classifier, client, prompts, parser));
        return head;
    }

    /** The chain without the known-fix stage, used when a diagnosis is forced again. */
    @Bean
    public DiagnosisHandler rediagnosisChain(RuleClassifier classifier, LlmClient client, PromptFactory prompts,
            LlmResponseParser parser) {
        var head = new RuleBasedHandler(classifier);
        head.setNext(new LlmHandler(client, prompts, parser))
                .setNext(new FallbackHandler());
        return head;
    }
}
