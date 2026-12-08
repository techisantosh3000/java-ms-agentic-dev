Goal: raise every topic below 4.0 in one pass and pass the static gate `python scripts/check_verdict9.py`. Edit in place; create a file only if it is missing. Never read or print `.env`. No git push. Do NOT start containers, run M4/M5/M6, or build images. Be factual: never write that something ran or was verified unless a committed log proves it.
Order: A, B, C, D, E, F, G, H, I, then the gate. After each part run `python scripts/check_verdict9.py` and fix what it names for that part.

PART A - SECRETS (blocks everything)
1. Run `python scripts/package_submission.py --explain`. It prints file:line:rule for every secret-like literal in source (never values). Remove EVERY one: use environment variables, `${VAR:?set in .env}` (no default) in compose, Kubernetes Secrets created at deploy time, Terraform variables with no default plus `sensitive = true` or `random_password`, CI `${{ secrets.X }}` or values generated in the job. Test fixtures: generate values at runtime (random UUID) instead of literals; for test passwords use a constant built from parts only if it is NOT secret-shaped, otherwise generate.
2. Named files that were flagged: `.github/workflows/ci.yml`, `bff/.../client/GatewayClient.java` (no static token; use only the session token), `SigV4Signer.java`, `infra/terraform/aws/main.tf`, `infra/terraform/aws/modules/cache/main.tf`, `scripts/smoke_test.py`, diagnosis-service test fixtures.
3. Repeat until `python scripts/secret_scan_evidence.py` prints `SECRET SCAN PASS (0 literals)`. That also writes `docs/evidence/secret-scan.md`.
4. Create `docs/SECRETS.md`: one table, secret -> source in compose / Kubernetes / Terraform / CI / tests / local dev; rotation steps; statement that no value is committed.
5. Add a unit test per previously flagged file that asserts it has no literal (call `scripts/secret_scan_evidence.scan(Path(file))` style or a regex).

PART B - OBSERVABILITY AND CROSS-CUTTING (runtime-proof by tests, not containers)
1. Per service one test (Logback JSON encoder output captured with an in-memory appender or `OutputCaptureExtension`) that asserts a log line is valid JSON containing timestamp, level, service name, `correlationId`, `traceId`. Fix the logging config where it fails.
2. `docs/evidence/structured-logging.md`: a sample JSON line per service copied from the test output (no secrets), plus the test class names.
3. `docs/evidence/correlation-trace.md`: one correlation id followed gateway -> service -> Kafka header -> consumer, citing the exact classes and the test that asserts it (add that test if missing: producer sets header, consumer MDC contains it).
4. `docs/evidence/cache-paths.md`: for EACH cached read path a table row: placement (where), TTL, invalidation trigger, metric name, test that proves a hit and an invalidation (add the test if missing).
5. Keep `docs/` cross-cutting table accurate to the code.

PART C - DELIVERY PIPELINE
1. `.github/workflows/ci.yml`: no literal credentials; add an explicit step `contract-tests` (`mvn -B -ntp -q test -Dtest=*Contract*`).
2. `docs/CI_CD.md`: table of EVERY job name in ci.yml -> what it proves -> the local command and evidence file that reproduces it. Separate "delivered locally" from "designed for cloud".

PART D - README (business framing and reviewer path)
Top of `README.md` add sections with these exact headings: `Target users`, `Success outcomes` (measurable, e.g. time to diagnosis, share of failures auto-categorised), `Out of scope`, `User journeys` (3 journeys, step by step, linking to the feature files), `Reviewer path` (how to log in through the UI and verify with the browser dev tools that only an HttpOnly session cookie exists and no bearer token reaches the browser, with the exact commands), `Test inventory` (table: suite, what it proves, path, highest value first). Also one short paragraph titled `Cloud: delivered vs designed` using the labels LOCAL / EMULATOR / REAL / DESIGNED-ONLY (the text must contain the words "designed only" and "emulator").

PART E - TEST AUTOMATION AND TRACEABILITY
1. Root/parent `pom.xml`: `jacoco-maven-plugin` with a `check` goal and a `<minimum>` rule at the threshold already used in docs (do not lower it; if coverage is below it, say so in docs/TESTING.md, do not hide it).
2. `docs/TESTING.md`: each suite -> what it proves -> path; quote the threshold with file and line.
3. `docs/TRACEABILITY.md`: generate with a script `scripts/gen_traceability.py` (create it, add a test): every id in `backlog/BACKLOG.md` -> feature file or test class -> main source file. Every id token like `ABC-12` in the backlog must appear. Unmapped ids are listed under "Gaps" with a reason.

PART F - CODE CRAFT AND CONTRACTS
1. Each of ingestion, incident, diagnosis, remediation, notification service gets a test whose class name contains `Contract` that loads its OpenAPI file from `api/openapi` and asserts the controller routes, methods and response codes match (fail the build on drift).
2. `docs/06-design-patterns.md`: every pattern claim cites a class as `ClassName.java` in backticks; delete any claim (Strategy was named) that has no class behind it. The gate checks that each cited `.java` exists.

PART G - DATABASE PER SERVICE (one container, separate databases)
1. Keep ONE PostgreSQL container. Add an init script (name contains `init`, e.g. `infra/postgres/init-databases.sql`) creating one DATABASE and one LOGIN ROLE per service (incident, diagnosis, remediation, notification, ingestion if it persists), each role owning only its database, passwords NOT in the script (set from env via a shell init wrapper using `psql -v`).
2. Point each service's datasource and Flyway at its own database and role through env; update compose and the Kubernetes manifests; update the tenant-isolation and Flyway tests to the new URLs.
3. `docs/DATA.md` (create if missing): contain the words "database per service"; ownership table service -> database -> role -> migrations path; add a superseding ADR note to the shared-schema ADR.

PART H - CLOUD NATIVE (honest emulator evidence)
1. If `scripts/cloud-evidence.ps1` is missing, do PART 6 of `codegen/tasks/verdict-7-cloud-only.md` completely (emulated S3 replacing MinIO, Terraform `endpoint_url`, the example, the script). If it exists, only check it still matches the compose service and bucket name.
2. Failure behaviour for that path: a test (WireMock or Testcontainers-free fake S3 client) proving diagnosis-service degrades correctly when the object store is unavailable or denies access (timeout, retry, circuit breaker or DLQ, metric incremented, no data loss). Document it.
3. `docs/CLOUD_NATIVE.md` (create or update): table concern -> LOCAL stand-in -> AWS managed service -> Terraform module -> status using ONLY the labels LOCAL, EMULATOR, REAL, DESIGNED-ONLY. S3 = EMULATOR; RDS, ElastiCache, Secrets Manager = DESIGNED-ONLY; nothing is labelled REAL.
4. `docs/evidence/cloud-native.md`: what the emulator run demonstrates, the failure-behaviour test, and one explicit sentence that real AWS was not used. The user runs `scripts/cloud-evidence.ps1` once afterwards.

PART I - PROVENANCE
`docs/PROVENANCE.md`: which tools were actually used (Claude Code, Antigravity advisor, local generators), which were not available (Slingshot used as prompt templates, Backlog.ai emulated locally, Jira not reachable), and what stood in for each. Link it from README and SUBMISSION. Use the same wording everywhere.

FINISH
Run: `python scripts/check_verdict9.py` and `python -m pytest -q codegen/tests` and `mvn -B -ntp -q -pl bff,diagnosis-service,incident-service -am test`. Print every PART as done / not done with files changed, then the full gate output. If a pom or protected file edit was blocked, print the exact snippet for the user.
