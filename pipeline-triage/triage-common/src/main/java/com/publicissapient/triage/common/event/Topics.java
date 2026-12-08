package com.publicissapient.triage.common.event;

/** Kafka topic names. */
public final class Topics {

    public static final String FAILURE_RECEIVED = "pipeline.failure.received.v1";
    public static final String INCIDENT_OPENED = "incident.opened.v1";
    public static final String INCIDENT_DIAGNOSED = "incident.diagnosed.v1";
    public static final String REMEDIATION_PROPOSED = "remediation.proposed.v1";
    public static final String REMEDIATION_EXECUTED = "remediation.executed.v1";
    public static final String INCIDENT_RESOLVED = "incident.resolved.v1";

    private static final String DLQ_SUFFIX = ".dlq";

    private Topics() {
    }

    /** Dead-letter topic of the given topic. */
    public static String dlq(String topic) {
        return topic + DLQ_SUFFIX;
    }
}
