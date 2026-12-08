-- Multi-tenancy: every row belongs to a tenant. Existing rows move to the tenant "default".

ALTER TABLE notification_delivery ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE notification_delivery ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE notification_delivery ADD CONSTRAINT ck_notification_delivery_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

ALTER TABLE processed_event ADD COLUMN tenant_id varchar(63) NOT NULL DEFAULT 'default';
ALTER TABLE processed_event ALTER COLUMN tenant_id DROP DEFAULT;
-- A write without a tenant carries a "__" marker and is refused.
ALTER TABLE processed_event ADD CONSTRAINT ck_processed_event_tenant CHECK (tenant_id ~ '^[a-z0-9][a-z0-9-]*$');

CREATE INDEX ix_notification_delivery_tenant ON notification_delivery (tenant_id, created_at);
