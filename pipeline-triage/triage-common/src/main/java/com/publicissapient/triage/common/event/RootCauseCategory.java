package com.publicissapient.triage.common.event;

/** Diagnosed root cause of a pipeline failure. */
public enum RootCauseCategory {
    SCHEMA_DRIFT,
    DATA_QUALITY,
    UPSTREAM_DELAY,
    TRANSIENT_INFRA,
    RESOURCE_EXHAUSTION,
    AUTH_PERMISSION,
    CODE_DEFECT,
    UNKNOWN
}
