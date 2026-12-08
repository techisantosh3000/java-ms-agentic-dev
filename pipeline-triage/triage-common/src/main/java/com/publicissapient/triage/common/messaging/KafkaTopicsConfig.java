package com.publicissapient.triage.common.messaging;

import com.publicissapient.triage.common.event.Topics;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declares every event topic and its dead-letter topic so that the Kafka admin client creates the missing ones at
 * start-up. Partition counts and retention follow {@code api/asyncapi/triage-events.yaml}; a dead-letter topic has as
 * many partitions as its source topic. Switch off with {@code triage.kafka.create-topics=false}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "triage.kafka.create-topics", havingValue = "true", matchIfMissing = true)
public class KafkaTopicsConfig {

    private static final Duration RETENTION = Duration.ofDays(7);
    private static final Duration DLQ_RETENTION = Duration.ofDays(14);
    private static final int HIGH_VOLUME_PARTITIONS = 6;
    private static final int LOW_VOLUME_PARTITIONS = 3;

    private final int replicas;

    public KafkaTopicsConfig(@Value("${triage.kafka.replicas:1}") int replicas) {
        this.replicas = replicas;
    }

    @Bean
    public NewTopic failureReceivedTopic() {
        return topic(Topics.FAILURE_RECEIVED, HIGH_VOLUME_PARTITIONS, RETENTION);
    }

    @Bean
    public NewTopic failureReceivedDlqTopic() {
        return topic(Topics.dlq(Topics.FAILURE_RECEIVED), HIGH_VOLUME_PARTITIONS, DLQ_RETENTION);
    }

    @Bean
    public NewTopic incidentOpenedTopic() {
        return topic(Topics.INCIDENT_OPENED, HIGH_VOLUME_PARTITIONS, RETENTION);
    }

    @Bean
    public NewTopic incidentOpenedDlqTopic() {
        return topic(Topics.dlq(Topics.INCIDENT_OPENED), HIGH_VOLUME_PARTITIONS, DLQ_RETENTION);
    }

    @Bean
    public NewTopic incidentDiagnosedTopic() {
        return topic(Topics.INCIDENT_DIAGNOSED, HIGH_VOLUME_PARTITIONS, RETENTION);
    }

    @Bean
    public NewTopic incidentDiagnosedDlqTopic() {
        return topic(Topics.dlq(Topics.INCIDENT_DIAGNOSED), HIGH_VOLUME_PARTITIONS, DLQ_RETENTION);
    }

    @Bean
    public NewTopic remediationProposedTopic() {
        return topic(Topics.REMEDIATION_PROPOSED, LOW_VOLUME_PARTITIONS, RETENTION);
    }

    @Bean
    public NewTopic remediationProposedDlqTopic() {
        return topic(Topics.dlq(Topics.REMEDIATION_PROPOSED), LOW_VOLUME_PARTITIONS, DLQ_RETENTION);
    }

    @Bean
    public NewTopic remediationExecutedTopic() {
        return topic(Topics.REMEDIATION_EXECUTED, LOW_VOLUME_PARTITIONS, RETENTION);
    }

    @Bean
    public NewTopic remediationExecutedDlqTopic() {
        return topic(Topics.dlq(Topics.REMEDIATION_EXECUTED), LOW_VOLUME_PARTITIONS, DLQ_RETENTION);
    }

    @Bean
    public NewTopic incidentResolvedTopic() {
        return topic(Topics.INCIDENT_RESOLVED, LOW_VOLUME_PARTITIONS, RETENTION);
    }

    @Bean
    public NewTopic incidentResolvedDlqTopic() {
        return topic(Topics.dlq(Topics.INCIDENT_RESOLVED), LOW_VOLUME_PARTITIONS, DLQ_RETENTION);
    }

    private NewTopic topic(String name, int partitions, Duration retention) {
        return TopicBuilder.name(name)
                .partitions(partitions)
                .replicas(replicas)
                .config(TopicConfig.RETENTION_MS_CONFIG, Long.toString(retention.toMillis()))
                .build();
    }
}
