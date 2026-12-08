-- Incident service schema. Flyway runs this inside the "incident" schema (spring.flyway.schemas).

CREATE TABLE incident (
    id                  uuid          PRIMARY KEY,
    fingerprint         char(64)      NOT NULL,
    orchestrator        varchar(32)   NOT NULL,
    pipeline_id         varchar(255)  NOT NULL,
    task_id             varchar(255)  NOT NULL,
    status              varchar(32)   NOT NULL
        CHECK (status IN ('OPEN', 'DIAGNOSED', 'REMEDIATING', 'RESOLVED', 'DISMISSED')),
    severity            varchar(16)   NOT NULL
        CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    occurrence_count    int           NOT NULL CHECK (occurrence_count >= 1),
    root_cause_category varchar(64),
    confidence          numeric(5, 4) CHECK (confidence BETWEEN 0 AND 1),
    opened_at           timestamptz   NOT NULL,
    diagnosed_at        timestamptz,
    resolved_at         timestamptz,
    resolution          text,
    resolved_by         varchar(255),
    version             bigint        NOT NULL DEFAULT 0
);

-- At most one non-terminal incident per fingerprint (dedup lookup and aggregate invariant).
CREATE UNIQUE INDEX ux_incident_active_fingerprint
    ON incident (fingerprint)
    WHERE status IN ('OPEN', 'DIAGNOSED', 'REMEDIATING');

CREATE INDEX ix_incident_status_opened_at ON incident (status, opened_at DESC);

CREATE INDEX ix_incident_pipeline_opened_at ON incident (pipeline_id, opened_at DESC);

CREATE TABLE failure_occurrence (
    event_id      uuid         PRIMARY KEY,
    incident_id   uuid         NOT NULL REFERENCES incident (id),
    run_id        varchar(255) NOT NULL,
    error_message text         NOT NULL,
    failed_at     timestamptz  NOT NULL
);

CREATE INDEX ix_failure_occurrence_incident_failed_at ON failure_occurrence (incident_id, failed_at DESC);

CREATE TABLE processed_event (
    event_id     uuid         PRIMARY KEY,
    consumer     varchar(100) NOT NULL,
    processed_at timestamptz  NOT NULL
);
