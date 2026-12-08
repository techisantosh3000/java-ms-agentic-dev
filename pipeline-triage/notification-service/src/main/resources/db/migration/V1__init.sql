-- Notification service schema. Flyway runs this inside the "notification" schema (spring.flyway.schemas).

CREATE TABLE notification_delivery (
    id          uuid        PRIMARY KEY,
    incident_id uuid        NOT NULL,
    event_type  varchar(64) NOT NULL,
    channel     varchar(32) NOT NULL,
    status      varchar(16) NOT NULL CHECK (status IN ('SENT', 'FAILED')),
    attempts    int         NOT NULL CHECK (attempts >= 1),
    created_at  timestamptz NOT NULL,
    sent_at     timestamptz
);

-- Delivery history of an incident.
CREATE INDEX ix_notification_delivery_incident ON notification_delivery (incident_id, created_at);

CREATE TABLE processed_event (
    event_id     uuid         PRIMARY KEY,
    consumer     varchar(100) NOT NULL,
    processed_at timestamptz  NOT NULL
);
