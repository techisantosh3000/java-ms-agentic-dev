package com.publicissapient.triage.incident.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.publicissapient.triage.common.event.FailureReceivedEvent;
import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.common.event.Topics;
import com.publicissapient.triage.common.messaging.EventJson;
import com.publicissapient.triage.common.security.TenantContext;
import com.publicissapient.triage.incident.domain.Incident;
import com.publicissapient.triage.incident.persistence.IncidentRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Two tenants report the same failure: each gets its own incident and cannot see the other's. */
@Testcontainers
@AutoConfigureMockMvc
class TenantIsolationIT extends ContainerTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    IncidentRepository incidents;

    @Autowired
    EventJson eventJson;

    @Test
    void aTenantCannotReadAnotherTenantsIncident() throws Exception {
        var fingerprint = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        publishAs("tenant-a", fingerprint);
        publishAs("tenant-b", fingerprint);

        var a = awaitIncident("tenant-a", fingerprint);
        var b = awaitIncident("tenant-b", fingerprint);
        assertThat(a.getId()).isNotEqualTo(b.getId());
        assertThat(a.getOccurrenceCount()).isEqualTo(1);
        assertThat(asTenant("tenant-b", () -> incidents.findById(a.getId()))).isEmpty();
        assertThat(TenantContext.asSystem(() -> incidents.findById(a.getId()))).isPresent();

        mvc.perform(get("/api/v1/incidents/{id}", a.getId()).with(viewer("tenant-a")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/incidents/{id}", a.getId()).with(viewer("tenant-b")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/incidents").with(viewer("tenant-c")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..pipelineId").isEmpty());
        mvc.perform(get("/api/v1/incidents/{id}", a.getId()).with(viewer(null)))
                .andExpect(status().isForbidden());
    }

    private Incident awaitIncident(String tenant, String fingerprint) {
        await().atMost(Duration.ofSeconds(30)).until(
                () -> asTenant(tenant, () -> incidents.findActiveByFingerprint(fingerprint)).isPresent());
        return asTenant(tenant, () -> incidents.findActiveByFingerprint(fingerprint)).orElseThrow();
    }

    private static RequestPostProcessor viewer(String tenant) {
        return jwt()
                .jwt(token -> {
                    token.subject("viewer");
                    if (tenant != null) {
                        token.claim("tenant_id", tenant);
                    }
                })
                .authorities(new SimpleGrantedAuthority("ROLE_VIEWER"));
    }

    private void publishAs(String tenant, String fingerprint) {
        var event = FailureReceivedEvent.of(Orchestrator.AIRFLOW, "orders", "load", "run-1", 1, Instant.now(),
                "boom", null, fingerprint, "corr-" + tenant, "test");
        var props = Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (var producer = new KafkaProducer<String, String>(props)) {
            var record = new ProducerRecord<>(Topics.FAILURE_RECEIVED, "orders", eventJson.write(event));
            record.headers().add(TenantContext.HEADER, tenant.getBytes(StandardCharsets.UTF_8));
            producer.send(record);
        }
    }
}
