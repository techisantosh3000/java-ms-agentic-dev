-- Multi-tenancy: every row belongs to a tenant. Existing rows move to the tenant "default".

ALTER TABLE incident ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE incident ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE incident ADD CONSTRAINT ck_incident_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE failure_occurrence ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE failure_occurrence ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE failure_occurrence ADD CONSTRAINT ck_failure_occurrence_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE processed_event ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE processed_event ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE processed_event ADD CONSTRAINT ck_processed_event_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

-- Deduplication is per tenant.
DROP INDEX ux_incident_active_fingerprint;
CREATE UNIQUE INDEX ux_incident_active_fingerprint
    ON incident (tenant_id, fingerprint)
    WHERE status IN ('OPEN', 'DIAGNOSED', 'REMEDIATING');
CREATE INDEX ix_incident_tenant_opened_at ON incident (tenant_id, opened_at DESC);
