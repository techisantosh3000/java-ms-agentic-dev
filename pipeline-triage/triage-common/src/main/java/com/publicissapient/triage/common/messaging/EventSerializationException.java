package com.publicissapient.triage.common.messaging;

/** An event could not be converted to or from JSON. */
public class EventSerializationException extends RuntimeException {

    public EventSerializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
