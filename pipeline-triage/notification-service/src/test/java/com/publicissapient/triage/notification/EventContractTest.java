package com.publicissapient.triage.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.notification.messaging.NotificationEventListener;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.Yaml;

/**
 * notification-service is event-only: it has no OpenAPI file and no REST route, so its contract is the AsyncAPI file.
 * Adding a controller or an OpenAPI file fails this test until a route-level contract test replaces the first check.
 */
class EventContractTest {

    @Test
    void thereIsNoRestApiAndNoOpenApiFile() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));

        scanner.addExcludeFilter((metadata, factory) -> factory != null
                && metadata.getResource().toString().contains("test-classes"));

        assertThat(scanner.findCandidateComponents("com.publicissapient.triage.notification")).isEmpty();
        assertThat(Path.of("..", "api", "openapi", "notification-service.yaml")).doesNotExist();
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyConsumedTopicIsDeclaredInTheAsyncApiFile() throws Exception {
        List<String> declared;
        try (var reader = Files.newBufferedReader(
                Path.of("..", "api", "asyncapi", "triage-events.yaml"), StandardCharsets.UTF_8)) {
            Map<String, Object> document = new Yaml().load(reader);
            declared = ((Map<String, Map<String, Object>>) document.get("channels")).values().stream()
                    .map(channel -> (String) channel.get("address"))
                    .toList();
        }
        var consumed = Arrays.stream(NotificationEventListener.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(KafkaListener.class))
                .filter(listener -> listener != null)
                .flatMap(listener -> Arrays.stream(listener.topics()))
                .toList();

        assertThat(consumed).isNotEmpty().doesNotHaveDuplicates();
        assertThat(declared).containsAll(consumed);
    }
}
