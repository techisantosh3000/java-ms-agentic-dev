-- Multi-tenancy: every row belongs to a tenant. Existing rows move to the tenant "default".

ALTER TABLE diagnosis ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE diagnosis ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE diagnosis ADD CONSTRAINT ck_diagnosis_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE known_fix ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE known_fix ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE known_fix ADD CONSTRAINT ck_known_fix_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE processed_event ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE processed_event ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE processed_event ADD CONSTRAINT ck_processed_event_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE known_fix DROP CONSTRAINT known_fix_pkey;
ALTER TABLE known_fix ADD PRIMARY KEY (tenant_id, fingerprint);
CREATE INDEX ix_diagnosis_tenant ON diagnosis (tenant_id, created_at);
