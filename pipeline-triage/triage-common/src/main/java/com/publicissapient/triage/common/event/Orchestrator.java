package com.publicissapient.triage.common.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Pipeline orchestrator that reported a failure. Serialised as its lowercase name. */
public enum Orchestrator {
    AIRFLOW,
    ADF,
    DATABRICKS,
    GENERIC;

    /**
     * Resolves a path segment or JSON value, ignoring case.
     *
     * @throws IllegalArgumentException if the value is null or unknown
     */
    @JsonCreator
    public static Orchestrator fromPath(String s) {
        for (var orchestrator : values()) {
            if (orchestrator.name().equalsIgnoreCase(s)) {
                return orchestrator;
            }
        }
        throw new IllegalArgumentException("Unknown orchestrator: " + s);
    }

    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }
}
