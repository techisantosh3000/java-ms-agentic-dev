-- Diagnosis service schema. Flyway runs this inside the "diagnosis" schema (spring.flyway.schemas).

CREATE TABLE diagnosis (
    id             uuid          PRIMARY KEY,
    incident_id    uuid          NOT NULL,
    fingerprint    char(64)      NOT NULL,
    orchestrator   varchar(32)   NOT NULL,
    pipeline_id    varchar(255)  NOT NULL,
    task_id        varchar(255)  NOT NULL,
    run_id         varchar(255)  NOT NULL,
    error_message  text          NOT NULL,
    category       varchar(64)   NOT NULL,
    confidence     numeric(5, 4) NOT NULL CHECK (confidence BETWEEN 0 AND 1),
    source         varchar(16)   NOT NULL
        CHECK (source IN ('KNOWN_FIX', 'RULE', 'LLM', 'FALLBACK')),
    explanation    text          NOT NULL,
    suggested_fix  text,
    llm_latency_ms int,
    created_at     timestamptz   NOT NULL
);

-- One diagnosis per incident (idempotent).
CREATE UNIQUE INDEX ux_diagnosis_incident ON diagnosis (incident_id);

CREATE INDEX ix_diagnosis_fingerprint ON diagnosis (fingerprint);

CREATE TABLE known_fix (
    fingerprint     char(64)    PRIMARY KEY,
    category        varchar(64) NOT NULL,
    fix             text        NOT NULL,
    times_applied   int         NOT NULL DEFAULT 0 CHECK (times_applied >= 0),
    last_applied_at timestamptz
);

CREATE INDEX ix_known_fix_category ON known_fix (category);

CREATE TABLE processed_event (
    event_id     uuid         PRIMARY KEY,
    consumer     varchar(100) NOT NULL,
    processed_at timestamptz  NOT NULL
);
