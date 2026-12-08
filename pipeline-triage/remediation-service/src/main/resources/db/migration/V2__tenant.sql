-- Multi-tenancy: every row belongs to a tenant. Existing rows move to the tenant "default".

ALTER TABLE remediation_policy ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE remediation_policy ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE remediation_policy ADD CONSTRAINT ck_remediation_policy_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE remediation_action ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE remediation_action ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE remediation_action ADD CONSTRAINT ck_remediation_action_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE processed_event ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE processed_event ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE processed_event ADD CONSTRAINT ck_processed_event_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE remediation_policy DROP CONSTRAINT remediation_policy_pkey;
ALTER TABLE remediation_policy ADD PRIMARY KEY (tenant_id, id);
CREATE INDEX ix_remediation_action_tenant ON remediation_action (tenant_id, status);
