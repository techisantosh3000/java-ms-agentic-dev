package com.publicissapient.triage.diagnosis.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Severity;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventJson;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/** IncidentOpened → chain (no known fix, no rule) → LLM via WireMock; an LLM outage falls back. */
@Testcontainers
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "triage.llm.provider=ollama",
        "triage.llm.timeout=5s"
})
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DiagnosisFlowIT {

    /** Matches none of the rule-classifier patterns. */
    private static final String UNMATCHED_ERROR =
            "Task exited with return code Negsignal.SIGKILL while running the dbt seed step";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("diagnosis");

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static final WireMockServer LLM = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        LLM.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("triage.llm.base-url", LLM::baseUrl);
    }

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    EventJson eventJson;

    @Autowired
    ObjectMapper objectMapper;

    @AfterAll
    static void stopWireMock() {
        LLM.stop();
    }

    @BeforeEach
    void resetLlm() {
        LLM.resetAll();
    }

    @Test
    @Order(1)
    void unmatchedErrorIsDiagnosedByTheLlm() throws Exception {
        var answer = objectMapper.writeValueAsString(Map.of(
                "category", "RESOURCE_EXHAUSTION",
                "confidence", 0.7,
                "explanation", "The worker was killed by the kernel, most likely out of memory.",
                "suggestedFix", "Raise the worker memory limit and re-run the task."));
        var body = objectMapper.writeValueAsString(Map.of(
                "model", "qwen3-coder:30b",
                "message", Map.of("role", "assistant", "content", answer),
                "done", true));
        LLM.stubFor(post(urlEqualTo("/api/chat")).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(body)));

        var diagnosed = openAndAwaitDiagnosis();

        assertThat(diagnosed.diagnosisSource()).isEqualTo(DiagnosisSource.LLM);
        assertThat(diagnosed.category()).isEqualTo(RootCauseCategory.RESOURCE_EXHAUSTION);
        assertThat(diagnosed.confidence()).isEqualTo(0.7);
    }

    @Test
    @Order(2)
    void llmOutageFallsBack() {
        LLM.stubFor(post(urlEqualTo("/api/chat")).willReturn(aResponse().withStatus(500)));

        var diagnosed = openAndAwaitDiagnosis();

        assertThat(diagnosed.diagnosisSource()).isEqualTo(DiagnosisSource.FALLBACK);
        assertThat(diagnosed.category()).isEqualTo(RootCauseCategory.UNKNOWN);
    }

    private IncidentDiagnosedEvent openAndAwaitDiagnosis() {
        var incidentId = UUID.randomUUID();
        var fingerprint = (incidentId.toString() + incidentId).replace("-", "");
        var opened = IncidentOpenedEvent.of(incidentId, fingerprint, Orchestrator.AIRFLOW, "marketing_seed",
                "dbt_seed", "manual__2026-11-27T03:15:00+00:00", UNMATCHED_ERROR, Severity.LOW,
                "corr-" + incidentId, "incident-service");

        try (var consumer = consumer(Topics.INCIDENT_DIAGNOSED)) {
            send(Topics.INCIDENT_OPENED, incidentId.toString(), eventJson.write(opened));
            var records = new ArrayList<ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
                return find(records, incidentId).isPresent();
            });
            return find(records, incidentId).orElseThrow();
        }
    }

    private Optional<IncidentDiagnosedEvent> find(List<ConsumerRecord<String, String>> records, UUID incidentId) {
        return records.stream()
                .map(r -> eventJson.read(r.value(), IncidentDiagnosedEvent.class))
                .filter(e -> e.incidentId().equals(incidentId))
                .findFirst();
    }

    private static void send(String topic, String key, String value) {
        var props = Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (var producer = new KafkaProducer<String, String>(props)) {
            var record = new ProducerRecord<>(topic, key, value);
            record.headers().add("tenantId", "default".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            producer.send(record);
            producer.flush();
        }
    }

    private static KafkaConsumer<String, String> consumer(String topic) {
        var props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        var consumer = new KafkaConsumer<String, String>(props);
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    @Test
    void knownFixesAreIsolatedByTenantIncludingUpdates(
            @Autowired com.publicissapient.triage.diagnosis.service.KnownFixService fixes) {
        var fingerprint = "c".repeat(64);
        var category = com.publicissapient.triage.common.event.RootCauseCategory.CODE_DEFECT;
        try {
            com.publicissapient.triage.common.security.TenantContext.set("tenant-a");
            fixes.upsert(fingerprint, category, "fix a");
            com.publicissapient.triage.common.security.TenantContext.set("tenant-b");
            org.assertj.core.api.Assertions.assertThat(fixes.find(fingerprint)).isEmpty();
            fixes.upsert(fingerprint, category, "fix b");
            com.publicissapient.triage.common.security.TenantContext.set("tenant-a");
            fixes.upsert(fingerprint, category, "fix a2");
            com.publicissapient.triage.common.security.TenantContext.set("tenant-b");
            org.assertj.core.api.Assertions.assertThat(fixes.list(category))
                    .filteredOn(fix -> fix.toView().toString().contains("fix "))
                    .singleElement()
                    .satisfies(fix -> org.assertj.core.api.Assertions.assertThat(fix.toView().toString())
                            .contains("fix b"));
        } finally {
            com.publicissapient.triage.common.security.TenantContext.clear();
        }
    }
}
