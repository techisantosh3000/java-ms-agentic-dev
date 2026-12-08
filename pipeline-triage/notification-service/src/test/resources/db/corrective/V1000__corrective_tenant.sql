-- Test only (docs/MIGRATIONS.md): a new migration corrects what an applied one did.
ALTER TABLE notification_delivery ALTER COLUMN tenant_id TYPE varchar(100);
UPDATE notification_delivery SET tenant_id = 'acme' WHERE tenant_id = 'default';
