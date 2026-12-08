package com.publicissapient.triage.remediation.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.publicissapient.triage.common.event.ActionStatus;
import com.publicissapient.triage.common.event.ActionType;
import com.publicissapient.triage.common.event.DiagnosisSource;
import com.publicissapient.triage.common.event.IncidentDiagnosedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.RemediationEvent;
import com.publicissapient.triage.common.event.RootCauseCategory;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventJson;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/** A confident transient-infrastructure diagnosis is retried automatically through the Airflow API. */
@Testcontainers
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "triage.orchestrator.mode=airflow",
        "AIRFLOW_USER=it-user",
        "AIRFLOW_PASSWORD=${random.uuid}"
})
@ActiveProfiles("test")
class RemediationFlowIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("remediation");

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    static final WireMockServer AIRFLOW = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        AIRFLOW.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("triage.orchestrator.airflow.base-url", AIRFLOW::baseUrl);
    }

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    EventJson eventJson;

    @AfterAll
    static void stopWireMock() {
        AIRFLOW.stop();
    }

    @Test
    void transientInfraDiagnosisIsRetriedAutomatically() {
        AIRFLOW.stubFor(post(urlPathMatching("/api/v1/dags/.+/dagRuns/.+/clear"))
                .willReturn(aResponse().withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"task_instances\": []}")));

        var incidentId = UUID.randomUUID();
        var fingerprint = (incidentId.toString() + incidentId).replace("-", "");
        var runId = "scheduled__2026-11-27T01:00:00+00:00";
        var diagnosed = IncidentDiagnosedEvent.of(incidentId, fingerprint, Orchestrator.AIRFLOW, "sales_ingest",
                runId, RootCauseCategory.TRANSIENT_INFRA, 0.9, DiagnosisSource.RULE,
                "Connection reset by peer while writing to the warehouse",
                "Retry the task with backoff; check the target service health if it fails again.",
                "corr-" + incidentId, "diagnosis-service");

        try (var consumer = consumer(Topics.REMEDIATION_EXECUTED)) {
            send(Topics.INCIDENT_DIAGNOSED, incidentId.toString(), eventJson.write(diagnosed));

            var records = new ArrayList<ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
                assertThat(statusesFor(records, incidentId))
                        .containsExactly(ActionStatus.EXECUTING, ActionStatus.SUCCEEDED);
            });
            var events = eventsFor(records, incidentId);
            assertThat(events).allSatisfy(e -> {
                assertThat(e.actionType()).isEqualTo(ActionType.AUTO_RETRY);
                assertThat(e.correlationId()).isEqualTo("corr-" + incidentId);
            });
        }

        // The run id is percent-encoded on the wire, so only the DAG part of the path is matched exactly.
        AIRFLOW.verify(1, postRequestedFor(urlPathMatching("/api/v1/dags/sales_ingest/dagRuns/.+/clear")));
    }

    private List<RemediationEvent> eventsFor(List<ConsumerRecord<String, String>> records, UUID incidentId) {
        return records.stream()
                .map(r -> eventJson.read(r.value(), RemediationEvent.class))
                .filter(e -> e.incidentId().equals(incidentId))
                .toList();
    }

    private List<ActionStatus> statusesFor(List<ConsumerRecord<String, String>> records, UUID incidentId) {
        return eventsFor(records, incidentId).stream().map(RemediationEvent::status).toList();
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
}
