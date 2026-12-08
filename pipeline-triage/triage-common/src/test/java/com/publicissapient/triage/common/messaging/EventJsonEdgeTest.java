package com.publicissapient.triage.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.publicissapient.triage.common.TestData;
import com.publicissapient.triage.common.event.IncidentOpenedEvent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EventJsonEdgeTest {

    private final EventJson json = new EventJson(new ObjectMapper());

    @ParameterizedTest
    @ValueSource(strings = {"", "line one\nline two", "quote \" backslash \\ unicode é中", "{\"not\":\"nested\"}"})
    void unusualErrorMessagesSurviveARoundTrip(String message) {
        var event = TestData.opened(message);

        assertThat(json.read(json.write(event), IncidentOpenedEvent.class)).isEqualTo(event);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[]", "{}", "not json"})
    void invalidPayloadsAreRejected(String payload) {
        assertThatThrownBy(() -> json.read(payload, IncidentOpenedEvent.class))
                .isInstanceOf(EventSerializationException.class);
    }
}
