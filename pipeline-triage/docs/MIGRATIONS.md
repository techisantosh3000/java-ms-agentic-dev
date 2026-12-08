# Database migrations

Flyway migrations live in `<service>/src/main/resources/db/migration` for incident, diagnosis, remediation and
notification, one schema per service. Each service applies its own when it starts.

## Policy: forward-fix only
There are **no down scripts**.

- A down script cannot bring back what the up script removed or overwrote, so it suggests a safety it does not give.
- A down script is a second migration path that is rarely run and so rarely proven.
- An applied migration is **never edited**: Flyway stores its checksum and refuses a changed file.

## Correcting a bad migration
1. Leave the applied file as it is.
2. Add the next version (`V<n+1>__<what_it_fixes>.sql`) that corrects the schema and the data.
3. Test it against a database that holds rows written before the bad migration was applied.
4. Deploy it like any other change.

A migration that fails part way is rolled back by PostgreSQL's transactional DDL (this applies to statements that can
run in a transaction); fix the file, which was never recorded as applied, and start the service again.

## Rollback path: restore
When data is lost or damaged and a further migration cannot rebuild it, restore the database from a dump. Drill:
`python scripts/backup_restore_drill.py`, [result](evidence/data/backup-restore.md) (PASS, run 20261204074214 UTC).
The restored tables were empty apart from schema history and one policy row, so the drill shows the mechanism, not
restore time at volume. Rows written after the dump are lost by a restore.

## Application rollback
Rolling back an image does not revert the database (`.github/workflows/cd-local.yml`), so a new migration should keep
the previous application version working. `V2__tenant.sql` does **not**: it requires `tenant_id` without a default, so
inserts from a build older than V2 fail. Add such a column in two releases (nullable or defaulted first).

## Proof
Each test runs against a `postgres:16-alpine` container (`mvn -B -ntp -q verify`, needs Docker): it applies the
versions up to the one before the latest, inserts a row, applies the latest, checks that the row survived, then applies
a corrective migration kept in the test resources and checks the column and the data. The corrective migration
(`src/test/resources/db/corrective`) is an example for the test and is not shipped with the application.

| Service | Test | Corrective migration |
|---|---|---|
| incident | [ForwardFixMigrationIT](../incident-service/src/test/java/com/publicissapient/triage/incident/it/ForwardFixMigrationIT.java) | [V1000](../incident-service/src/test/resources/db/corrective/V1000__corrective_tenant.sql) |
| diagnosis | [ForwardFixMigrationIT](../diagnosis-service/src/test/java/com/publicissapient/triage/diagnosis/it/ForwardFixMigrationIT.java) | [V1000](../diagnosis-service/src/test/resources/db/corrective/V1000__corrective_tenant.sql) |
| remediation | [ForwardFixMigrationIT](../remediation-service/src/test/java/com/publicissapient/triage/remediation/it/ForwardFixMigrationIT.java) | [V1000](../remediation-service/src/test/resources/db/corrective/V1000__corrective_tenant.sql) |
| notification | [ForwardFixMigrationIT](../notification-service/src/test/java/com/publicissapient/triage/notification/it/ForwardFixMigrationIT.java) | [V1000](../notification-service/src/test/resources/db/corrective/V1000__corrective_tenant.sql) |

Each service also has a `FlywayMigrationIT`: all migrations apply to an empty database and a changed checksum is
refused.
