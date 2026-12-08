package com.publicissapient.triage.common.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.publicissapient.triage.common.event.TriageEvent;
import org.springframework.stereotype.Component;

/** JSON codec for event payloads; dates are always written as ISO-8601 strings. */
@Component
public final class EventJson {

    private final ObjectMapper mapper;

    public EventJson(ObjectMapper objectMapper) {
        // Work on a copy so the application-wide mapper is left untouched.
        this.mapper = objectMapper.copy()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public String write(TriageEvent e) {
        try {
            return mapper.writeValueAsString(e);
        } catch (JsonProcessingException ex) {
            throw new EventSerializationException("Cannot serialise event " + e.eventId(), ex);
        }
    }

    public <T extends TriageEvent> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new EventSerializationException("Cannot deserialise " + type.getSimpleName(), ex);
        }
    }
}
