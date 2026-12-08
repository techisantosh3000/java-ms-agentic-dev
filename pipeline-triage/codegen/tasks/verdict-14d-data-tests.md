Data design tests and pipeline-generated review artifacts. Never read or print `.env`. No git push. Do not edit pom.xml; if a change needs a pom.xml edit, stop and say which one. Nothing may be fabricated: link only real tests and real files. Do not add scripts beyond those named here.

PART G - DATA DESIGN TESTS (reviewer criteria "Migrations and Indexes" and "DB caching": both scored 4.0, target 5)
1. Migrations: write `docs/MIGRATIONS.md`: the policy is forward-fix only (no down scripts) and why, the restore drill as the rollback path (link its result), and how a bad migration is corrected with a new one. Prove it with a test against the real database container: apply migrations up to the version before the latest, insert rows, apply the latest, assert the rows survive; then apply a small corrective migration kept in the test resources and assert the schema and data are right. Do not invent results; link the test.
2. Cache: for every path in `docs/evidence/cache-paths.md` there must be tests for hit, miss, invalidation and cache unavailable (the call still succeeds from the database, no error reaches the caller, a fallback counter is incremented). Add the missing tests and, where missing, Micrometer counters for hits, misses, evictions and fallbacks; assert them in the tests and list the metric names in the cache summary table in REVIEWER.md with the proving test for each.
3. Configuration: the connection pool size, connection timeout, idle timeout and statement timeout are set explicitly in each service's config. `docs/DB_TUNING.md` gives the reason for each value. A test asserts the effective bound values.

PART H - REVIEW ARTIFACTS FROM THE SAME RUN (reviewer stretch goal)
After the smoke step, `scripts/deploy_local.ps1` and `.github/workflows/cd-local.yml` also run `python scripts/gen_test_index.py` and store `docs/evidence/test-index.md` together with the smoke log in the same uploaded artifact. If the stack is down nothing is generated and the run fails. Do not add new scripts beyond those already named in this task.

Extend the existing `scripts/check_verdict14.py` to fail when `docs/MIGRATIONS.md` is missing or a cache path has no test listed in the cache summary table.

FINISH: run `python -m pytest -q codegen/tests` and `python scripts/check_verdict14.py`. Print per part done / not done.
