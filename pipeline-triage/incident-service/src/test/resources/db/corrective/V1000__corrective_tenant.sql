-- Test only (docs/MIGRATIONS.md): a new migration corrects what an applied one did. V2 moved every existing row to
-- the tenant "default"; this widens the column and moves the rows to their real tenant.
ALTER TABLE incident ALTER COLUMN tenant_id TYPE varchar(100);
UPDATE incident SET tenant_id = 'acme' WHERE tenant_id = 'default';
