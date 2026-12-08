Goal: fix every Verdict round-4 finding in ONE run. NO re-run of M4/M5/M6, no Docker builds, no containers started by you. Static checks and targeted unit tests only. Edit existing files in place; create only if missing. Never read or print `.env`. No git push. If a `pom.xml` edit is denied, do not work around it: print the exact snippet for the user and continue.
Rules for all docs: every claim cites a file path that exists; label each capability as LOCAL PROOF, EMULATOR PROOF, REAL CLOUD PROOF or DESIGNED ONLY. Prefer generating tables from the code with scripts so they cannot drift (wire new checks into `scripts/check_docs.py`).

PART A - SECRETS (release blocker, do first)
1. Run `python scripts/package_submission.py --dry-run`; it lists every file that still holds secret-like literals (it never prints values). Fix ALL of them in the source, and in particular: `.github/workflows/ci.yml`, `bff/**/client/GatewayClient.java`, `diagnosis-service/**/archive/SigV4Signer.java`, `infra/terraform/aws/main.tf`, `infra/terraform/aws/modules/cache/main.tf`, `scripts/smoke_test.py`.
2. How: code reads env/config only; CI uses `${{ secrets.X }}`; Terraform secrets have NO default, are `sensitive = true`, generated with `random_password` or read from Secrets Manager (the cache module `auth_token`/password too); test helpers build fake values at runtime; REPLACE every fallback literal such as `${VAR:-somevalue}` for a secret with `${VAR:?set VAR in .env}` (compose), a Secret reference (k8s), a required variable (Terraform). Rename identifiers whose name looks like a credential but hold a constant (e.g. a header name or algorithm id) so they do not read as secrets (`AUTH_HEADER`, `SIGNING_ALGORITHM`).
3. `docs/SECRETS.md`: table secret -> purpose -> where defined (.env.example name) -> how supplied at runtime in compose / k8s (Secret or ExternalSecret) / Terraform (variable or random_password) / CI (secret name) / tests (generated). State: dev values are local-only and must be rotated by changing `.env`; nothing real is committed.
4. Extend `SecretHygieneTest` (or the pytest equivalent) so each of the six files above has its own assertion. Final check: `python scripts/package_submission.py --no-mask --dry-run` must report nothing.

PART B - BFF
1. `GatewayClient` may obtain the downstream token ONLY from the authenticated server-side session (`SessionAccessToken`/authorized-client); no static, default or fallback token anywhere. Keep `BffTokenRelayE2ETest` as proof and add one assertion: a call without a session never reaches the gateway stub.
2. `docs/BFF_SESSION.md`: add a table (generate from controllers and gateway routes): frontend route -> BFF endpoint -> gateway route -> downstream service endpoint, plus the session lifecycle (login, renewal, logout).

PART C - CONTAINERIZATION EVIDENCE
1. `scripts/check_containers.py` (create if missing, no Docker needed): parse every Dockerfile, docker-compose.yml and k8s/base/*.yaml; for each service report in `docs/evidence/container-hardening.md` (generated, committed): numeric non-root USER, pinned tag/digest (no latest), HEALTHCHECK or probes, `.dockerignore`, no secrets in ARG/ENV, compose `cap_drop`/`read_only`/`no-new-privileges`, k8s `runAsNonRoot`, `readOnlyRootFilesystem`, `capabilities.drop: [ALL]`, seccomp `RuntimeDefault`, resource limits. Fix every failing item in the Dockerfiles/manifests.
2. If `trivy` is installed, the script also runs `trivy config` and `trivy fs --scanners vuln,secret .` (no image pulls) and saves the summaries under `docs/evidence/trivy-config.txt` and `trivy-fs.txt`; if not installed it writes "NOT RUN: trivy not installed" (never fake a result). Wire into `check_docs.py`.

PART D - OBSERVABILITY EVIDENCE
1. Alert rules: `infra/**/prometheus` rules get unit tests (`promtool test rules`) in a `tests/alerts_test.yml`, one case per alert; `scripts/check_alerts.py` runs `docker run --rm --entrypoint promtool <the prom image already used in compose> check rules / test rules` and prints `ALERTS PASS/FAIL` (skips with a clear message when Docker is unavailable). Add an SLO section with a multi-window burn-rate alert for ingestion availability and diagnosis latency.
2. A dashboard check in `check_docs.py`: each Grafana JSON parses, every panel has a datasource and a non-empty query.
3. `docs/OBSERVABILITY.md`: evidence matrix signal -> config file -> artifact proving it (use existing logs under `logs/` and `evidence/`, do not re-run) -> PROVEN LOCALLY / DOCUMENTED ONLY. Keep the traced walkthrough with one correlation id across log, metric and trace.
4. `docs/RUNBOOKS.md`: mark every recovery step EXERCISED (with the evidence file) or DOCUMENTED ONLY, plus a short operator checklist at the top.

PART E - CROSS CUTTING AND CODE CRAFT
1. `scripts/check_cross_cutting.py`: for each service verify JSON logging config, common `ProblemDetail` error handling, correlation filter, audit logger usage, health/metrics exposure, config via env; generate the table in `docs/CROSS_CUTTING.md`; fix deviations.
2. `docs/06-design-patterns.md`: for every pattern claimed, give the concrete class path(s) found by search; REMOVE any claim without code (the review names Strategy). Add a check that every path cited in that file exists.

PART F - PLANNING
1. `backlog/generate_backlog.py`: publish the hierarchy in `backlog/BACKLOG.md` as Epic > Feature > Story (nested headings, counts, estimates, and the feature file link for each story whose tag matches a `.feature`). Regenerate BACKLOG.md and BOARD.md.
2. `docs/PLAN.md`: add "How estimates shaped sequencing and what changed during execution" from backlog estimates, `docs/STATUS.md`, checkpoints and git history (`git log --date=short` summary per milestone; real events only, e.g. M4 evidence rework, Verdict rounds).
3. State plainly that the repository backlog is the authoritative source and that no Jira/Backlog.ai board export exists (Jira was unreachable).

PART G - ARCHITECTURE, DATA, DOMAIN
1. `docs/ARCHITECTURE_NOTE.md` (one page) + ADR: why the shared `triage-common` library (events, security, errors, logging only; no entities or domain logic; versioned; the only allowed inter-module dependency) and the shared PostgreSQL instance with separate schemas and per-service DB roles do not undermine independence. Add a service-decomposition table: service -> bounded context -> sync/async coupling -> cohesion argument -> why not merged -> why not split -> evidence of independent deployability (own Dockerfile, manifest, schema, migrations). Include a "not a distributed monolith" checklist.
2. `scripts/check_boundaries.py`: FAIL if a service imports another service's packages (except triage-common) or SQL/Flyway references another service's schema; add to `check_docs.py`; list results in the note.
3. `docs/DATA.md` generated from Flyway migrations: per service schema, tables, tenant column, indexes, migration policy, retention, backup/restore pointer.
4. Domain: put the measurable outcomes in ONE place (README top and `docs/01-problem-statement.md`), keep the outcome -> epic -> story -> service -> test table, and add the context-map table with relationship type and the implementing class for each pair.

PART H - TESTING GUIDE
`docs/TESTING.md`: which suites prove unit behaviour, contract alignment, web layer, messaging flow, tenancy, security, local deploy smoke (class names, feature files, command to run each); quote the exact JaCoCo threshold configuration with the pom file and line number and state the 60% floor; link the feature files from `docs/PLAN.md` and BACKLOG.md. Show the floor in the README testing line.

PART I - CLOUD AND DELIVERY HONESTY
1. README top box and `docs/CLOUD_NATIVE.md`: one table, rows = each dependency (PostgreSQL, Redis, Kafka, object storage, secrets, identity, monitoring), columns = LOCAL PROOF / EMULATOR PROOF / REAL CLOUD PROOF, each cell links the evidence file or says NONE. State that the demonstrated deployment target is local k3s and Docker Compose, and AWS is designed-only except the emulated S3 path. Remove any sentence implying more.
2. `docs/CI_CD.md`: table CI job -> local equivalent -> evidence artifact -> status; run `actionlint` on workflows if installed and save `docs/evidence/actionlint.txt` (NOT RUN if absent).

PART J - PROVENANCE
`docs/PROVENANCE.md`: each major artifact -> tool that actually produced it (Claude Code, Antigravity advisor, Bodhi workflow with run id from `bodhi/run-id.txt`, scripts) and plainly list what was NOT used directly (Slingshot, Backlog.ai, Sling, Jira) and what stood in locally. Make `scripts/package_submission.py` add this file to the zip and link it from SUBMISSION.md (add a test).

FINISH
Update `docs/VERDICT-FIXES.md` (round 4: finding -> fix -> file). Run only: `python scripts/check_docs.py`, `python scripts/gen_c4.py` (only if service lists changed), `python -m pytest -q codegen/tests`, and `mvn -B -ntp -q -pl bff,diagnosis-service -am test` for the two Java modules you touched. Print Part -> done / not done, files changed, and any pom snippet the user must apply.
