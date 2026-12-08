-- Test only (docs/MIGRATIONS.md): a new migration corrects what an applied one did.
ALTER TABLE diagnosis ALTER COLUMN tenant_id TYPE varchar(100);
UPDATE diagnosis SET tenant_id = 'acme' WHERE tenant_id = 'default';
