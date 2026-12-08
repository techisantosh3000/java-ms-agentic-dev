-- Remediation service schema. Flyway runs this inside the "remediation" schema (spring.flyway.schemas).

CREATE TABLE remediation_policy (
    id                    bigint           PRIMARY KEY CHECK (id = 1),
    auto_retry_categories varchar(255)     NOT NULL,
    min_confidence        double precision NOT NULL CHECK (min_confidence BETWEEN 0.5 AND 1),
    max_attempts          int              NOT NULL CHECK (max_attempts BETWEEN 1 AND 5),
    auto_retry_enabled    boolean          NOT NULL
);

INSERT INTO remediation_policy (id, auto_retry_categories, min_confidence, max_attempts, auto_retry_enabled)
VALUES (1, 'TRANSIENT_INFRA,UPSTREAM_DELAY', 0.80, 3, true);

CREATE TABLE remediation_action (
    id            uuid         PRIMARY KEY,
    incident_id   uuid         NOT NULL,
    action_type   varchar(16)  NOT NULL
        CHECK (action_type IN ('AUTO_RETRY', 'MANUAL_FIX')),
    status        varchar(32)  NOT NULL
        CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'EXECUTING', 'SUCCEEDED', 'FAILED')),
    attempt       int          NOT NULL CHECK (attempt >= 1),
    orchestrator  varchar(32),
    pipeline_id   varchar(255),
    run_id        varchar(255),
    suggested_fix text,
    decided_by    varchar(255),
    reason        text,
    created_at    timestamptz  NOT NULL,
    updated_at    timestamptz  NOT NULL,
    version       bigint       NOT NULL
);

-- Approval queue.
CREATE INDEX ix_remediation_action_pending ON remediation_action (status) WHERE status = 'PENDING_APPROVAL';

-- Attempt history.
CREATE INDEX ix_remediation_action_incident ON remediation_action (incident_id, created_at);

CREATE TABLE processed_event (
    event_id     uuid         PRIMARY KEY,
    consumer     varchar(100) NOT NULL,
    processed_at timestamptz  NOT NULL
);
