package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Topics;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KafkaTopicsConfigTest {

    private static final String SEVEN_DAYS_MS = "604800000";
    private static final String FOURTEEN_DAYS_MS = "1209600000";

    private static final Map<String, Integer> PARTITIONS = Map.of(
            Topics.FAILURE_RECEIVED, 6,
            Topics.INCIDENT_OPENED, 6,
            Topics.INCIDENT_DIAGNOSED, 6,
            Topics.REMEDIATION_PROPOSED, 3,
            Topics.REMEDIATION_EXECUTED, 3,
            Topics.INCIDENT_RESOLVED, 3);

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(KafkaTopicsConfig.class);

    @Test
    void declaresEveryTopicAndItsDeadLetterTopicWithPartitionsAndRetention() {
        contextRunner.run(context -> {
            var topics = context.getBeansOfType(NewTopic.class).values().stream()
                    .collect(Collectors.toMap(NewTopic::name, Function.identity()));

            assertThat(topics).hasSize(12);
            PARTITIONS.forEach((name, partitions) -> {
                assertTopic(topics.get(name), partitions, SEVEN_DAYS_MS);
                assertTopic(topics.get(Topics.dlq(name)), partitions, FOURTEEN_DAYS_MS);
            });
        });
    }

    @Test
    void usesTheConfiguredReplicationFactor() {
        contextRunner.withPropertyValues("triage.kafka.replicas=3").run(context ->
                assertThat(context.getBeansOfType(NewTopic.class).values())
                        .hasSize(12)
                        .allSatisfy(topic -> assertThat(topic.replicationFactor()).isEqualTo((short) 3)));
    }

    @Test
    void declaresNothingWhenTopicCreationIsSwitchedOff() {
        contextRunner.withPropertyValues("triage.kafka.create-topics=false").run(context ->
                assertThat(context).doesNotHaveBean(NewTopic.class));
    }

    private static void assertTopic(NewTopic topic, int partitions, String retentionMs) {
        assertThat(topic).isNotNull();
        assertThat(topic.numPartitions()).isEqualTo(partitions);
        assertThat(topic.replicationFactor()).isEqualTo((short) 1);
        assertThat(topic.configs()).containsEntry("retention.ms", retentionMs);
    }
}
