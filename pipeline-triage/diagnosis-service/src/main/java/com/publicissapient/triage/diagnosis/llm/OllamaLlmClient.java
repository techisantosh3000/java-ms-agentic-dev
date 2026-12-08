package com.publicissapient.triage.diagnosis.llm;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Adapter for the Ollama chat API. Not final: the circuit breaker needs a class proxy. */
@Component
@ConditionalOnProperty(name = "triage.llm.provider", havingValue = "ollama")
public class OllamaLlmClient implements LlmClient {

    private final RestClient restClient;
    private final String model;

    public OllamaLlmClient(RestClient.Builder builder,
            @Value("${triage.llm.base-url:http://localhost:11434}") String baseUrl,
            @Value("${triage.llm.model:qwen3-coder:30b}") String model,
            @Value("${triage.llm.timeout:20s}") Duration timeout) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(timeout);
        requestFactory.setReadTimeout(timeout);
        this.restClient = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.model = model;
    }

    @Override
    @CircuitBreaker(name = "llm")
    public String complete(String systemPrompt, String userPrompt) {
        var request = new ChatRequest(model, false, "json", new Options(0),
                List.of(new Message("system", systemPrompt), new Message("user", userPrompt)));
        var response = restClient.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(ChatResponse.class);
        if (response == null || response.message() == null || response.message().content() == null) {
            throw new IllegalStateException("Ollama response has no message content");
        }
        return response.message().content();
    }

    private record ChatRequest(String model, boolean stream, String format, Options options,
            List<Message> messages) {
    }

    private record Options(int temperature) {
    }

    private record Message(String role, String content) {
    }

    private record ChatResponse(Message message) {
    }
}
