# Status

Read first by Antigravity and Claude. Update after each batch of steps (1-2 lines).

## Current position
- **Milestone:** M2 (core services) checkpoint
- **Done:** M1 (design, specs, backlog, validated); codegen steps 00-13
- **M2 gate:** PASS except check 2f: notification-service has no security test
  (event-only service, no REST API by design; actuator health/prometheus are permitAll per contract)
- **Next:** close 2f → re-run `/milestone-gate M2` → step 14 (M3: Kafka retry, DLQ, correlation IDs)

## Milestone checkpoints
### ✓ M1 Checkpoint: Architecture & Design + Backlog (DONE, validated by `scripts/validate-m1.sh`)
| Checkpoint item | Artifact | Status |
|---|---|---|
| Problem statement & value proposition | `docs/01-problem-statement.md` | ✓ |
| Domain model (bounded contexts, aggregates, entities, value objects) | `docs/02-domain-model.md` | ✓ |
| Context map | `docs/02-domain-model.md` (Context map section) | ✓ |
| C4 diagrams (Context + Container), service topology | `docs/03-c4-architecture.md` | ✓ |
| API specs: OpenAPI 3.0 (4 services) | `api/openapi/*.yaml` | ✓ lint 0 errors |
| Event specs: AsyncAPI | `api/asyncapi/triage-events.yaml` | ✓ valid |
| DB schema (ER diagram), indexes, storage & caching | `docs/04-data-storage.md` | ✓ |
| Security design (OAuth2/JWT flow, RBAC matrix, gateway routing, secrets) | `docs/05-security.md` | ✓ |
| GoF / design patterns | `docs/06-design-patterns.md` | ✓ |
| Jira backlog: 8 epics, 20 stories, 53 sub-tasks | `backlog/jira-import.csv`, `backlog/BACKLOG.md` | ✓ (CSV; Jira import pending access) |

### M2 Checkpoint: Spring Boot services, OAuth2/JWT, API Gateway, tests (IN PROGRESS)
| Item | Status |
|---|---|
| 7 modules generated (steps 01-13), 492 unit tests pass | ✓ |
| Controllers + security tests for REST services; gateway security test | ✓ |
| No hard-coded secrets | ✓ |
| notification-service security test (2f) | ✗ open |

### M3-M6
| Milestone | Steps | Status |
|---|---|---|
| M3 Integration & messaging | 14 | ☐ |
| M4 Testing (scenarios, ITs, BDD, 60% coverage) | 15-16 | ☐ |
| M5 Containers, local k3s, Terraform, CI/CD | 17-18 | ☐ |
| M6 Observability, docs, demo | 19-20 | ☐ |

## Decisions
- Runtime: Windows + Rancher Desktop (dockerd/moby + k3s). Local deployment only, no AWS/GCP.
- Code changes: Claude Code only, via `.\codegen\run-claude.ps1`. Antigravity: advisor, read-only.
- Models: Sonnet by default; Opus for steps 07, 13, 15.
- Jira: not reachable. Backlog kept in `backlog/jira-import.csv` and `backlog/BACKLOG.md`.
- Diagnosis LLM runs as the `stub` provider locally (no local model; ~15 GB free disk).

## Open issues
- 2f: add NotificationSecurityTest (health + prometheus open, other paths 401 without token)
- `docs/checkpoints/M2.md` not saved yet (re-run the gate with `--permission-mode acceptEdits`)

## Log
- 2026-11-26: steps 00-13 generated; M2 gate run: 492 tests pass, no hard-coded secrets
- 2026-11-27: Lessons baked in (docs/LESSONS.md): full image tags + `scripts/check_images.py`, `.env.example`, compose build-then-wait, notification security test, CORS for explorer, evidence-based M5/M6 gates, `scripts/run-all.ps1`, `scripts/reset-for-rerun.ps1`, API explorer (`scripts/explorer.ps1`), `docs/ENDPOINTS.md`. Run `scripts/apply-permissions.ps1` once.
- 2026-11-27: Intermittent `GatewaySecurityTest` timeout fixed with a 30 s test client timeout (L15).
- 2026-11-30: Verdict task 1: secrets moved to env, audit logging, CodeQL/SBOM, gateway protections; `mvn verify` passed.
- 2026-11-30: Fixed unclosed zip handles in `test_package` (Python tests: 84 run, 1 skipped, no errors). Open: `.env.example` is read-denied, so its variable names are unconfirmed.
- 2026-11-30: Fixed missing gateway audit of successful authentication; gateway audit lines now carry role and tenant. Terraform validate, Compose config (template values) and kustomize render passed.
- 2026-11-30: Verdict task 1 re-checked: `mvn verify` and the packaging dry run passed; removed quoted fake passwords from the M2 report; open items listed in docs/VERDICT-FIXES.md.
- 2026-11-30: Multi-tenancy (`tenant_id` claim, `@TenantId`, Kafka `tenantId` header, `V2__tenant.sql`), S3-compatible log archive (MinIO), HPA/PDB/NetworkPolicy/graceful shutdown, docs/CLOUD_NATIVE.md. `mvn verify` passed (unit and integration tests); adapter checked against a running MinIO. NOT run: `evidence.ps1 -M5` and `kubectl apply --dry-run=client` (approval required), so the k3s deploy, new realm import and NetworkPolicies are unverified.
- 2026-11-30: `evidence.ps1 -M5` passed on k3s (`logs/m5-deploy-20261130-1339.log`: client dry run, deploy, smoke test); 10 log objects found in MinIO. Fixed on the way: image check under a Docker Hub rate limit (L27), missing `triage_dev_password` in an old tfvars (L28), the realm `subPath`/label that had not actually been applied (L26), and Terraform's namespace-wide ingress allows, removed so the per-service NetworkPolicies take effect. Not verified: that blocked connections are refused, the compose stack as a whole, and the presigned URL endpoint on k3s.
- 2026-11-30: Browser path added, BLOCKED on the BFF: `frontend/` (6 Vitest tests and the image build pass in Docker) and `bff/` sources, tests, manifests and spec. Writing `pom.xml` is denied, so the BFF is not compiled or tested; enable it with `bff/README.md`. Not run: compose up of the UI path, smoke test, k3s deploy, browser login.
- 2026-11-30: Retried: the `pom.xml` deny rule is still in `.claude/settings.json`, so the BFF stays blocked. Fixed the stale `scripts/test_image_tags.py` (L30); all `scripts/test_*.py` tests pass.
- 2026-11-30: review round 2: secrets, BFF with server-side session in the standard run path, quality gates, architecture
  evidence. Live deployment, frontend build and CI not re-run; open items in docs/VERDICT-FIXES.md.
- 2026-11-30: review round 2, second pass: `infra/terraform/aws/` and `k8s/overlays/aws/` added, remaining `TestData`
  builders, ADR-0003 and positioning text. `mvn -B -ntp -q verify` passed (689 tests, lowest module coverage 89.2 %);
  frontend tests and build passed in Docker; Terraform fmt and validate passed (`logs/terraform-validate.log`) and the
  local overlay passed the client dry run. The k3s deploy of M5 FAILED: `app.localhost` does not resolve (hosts file).
- 2026-12-01: secret hygiene at source (L33). Masker false positives fixed, `scripts/test_secret_hygiene.py` added, Terraform
  secret variables without a value default, `backend.tf.example`, BFF end-to-end token relay test and `docs/BFF_SESSION.md`.
  Open: `.env.example` still holds values (this session may not read or edit it); `test_env_example_holds_names_only`
  was not run and is expected to fail until `infra/local/env.template` is copied over it.
- 2026-12-01 Review round 3: generated C4 and design docs, docs gate extended, containers and pipeline hardened. Static checks only; the hardened stack has not been started (docs/VERDICT-FIXES.md).
- 2026-12-01 Secrets task re-verified: `mvn -B -ntp -q verify`, AWS Terraform validate and the unmasked packaging dry run
  passed; script tests 43 run, 1 failed (`test_env_example_holds_names_only`, `.env.example` is read-denied and unchanged).
  gitleaks not run locally.
- 2026-12-01 Round 3 audit: C3 now shows unannotated classes, gateway routes in its design page, CodeQL for TypeScript, frontend test report, tflint on the local Terraform; Terraform fmt/validate and the three overlay renders passed (docs/VERDICT-FIXES.md).
- 2026-12-01: MinIO replaced by an S3 API emulator (LocalStack 4.14) provisioned by the Terraform `object-store` module; `scripts/cloud-evidence.ps1` added (docs/CLOUD_NATIVE.md, ADR-0009). Passed: codegen tests, diagnosis-service unit tests, image check, `docker compose config -q`, kustomize render. NOT run: any container, the evidence script, `terraform validate` (local provider cache broken, see LESSONS), `kubectl apply --dry-run=client` (approval required).
- 2026-12-01: Emulator example pinned to AWS provider 5.99.1; `terraform validate` passed for it and for the local k8s root, and for the AWS root on a scratch copy at 5.99.1. Still open: the broken 5.100.0 provider links (L36) and `kubectl apply --dry-run=client`.
- 2026-12-01: Added `BffSecurityTest` (8 tests) for the M4 security-test row (L37); `mvn -B -ntp -q -pl bff -am test` passed. M4 gate not re-run.
- 2026-12-01 Review round 4: static evidence checks, generated documents, secret scanner repair, infrastructure manifest hardening and SLO alerts (not deployed, promtool not run). Open items in docs/VERDICT-FIXES.md.
- 2026-12-01 Verdict round 9: secret literals removed (scan 0), structured-log, correlation, cache, contract and object-store failure tests, database per service (L39-L41). Not run: containers, M4/M5/M6, integration tests, the new init script against PostgreSQL, cloud-evidence, frontend tests. Existing postgres volumes need the step in docs/DATA.md.
- 2026-12-02: Compose `backend` made non-internal. Windows reachability still fails on 6 ports (8080, 8086, 8180, 9090, 16686, 4566) with healthy containers; a fresh host port works, so the cause is stale port state in the Rancher VM, not the compose networks (L42). Needs a Rancher Desktop restart, then `python scripts/check_ports.py --wait 120`.
- 2026-12-02: Also tried, without lasting effect: `down`/`up` cycles (one cycle freed 8080/8086/8180, not repeatable), single-container restarts, pinned container IP, 0.0.0.0 publish. Only an unused host port (19090) answered. Next step is a Rancher Desktop restart.
- 2026-12-03: Quality-gate task BLOCKED on `Edit(./**/pom.xml)`; see docs/POM_PENDING.md (unapproved lines in `pom.xml` await a keep or revert decision). Added Checkstyle and SpotBugs by coordinates, data evidence and restore drill scripts (not run), Flyway migration tests, `scripts/check_quality.py`.
- 2026-12-04: Added source architecture rules (three records moved down a layer), PIT through `scripts/mutation.py` (90 % and 91 %), notification repository IT. Spotless and ArchUnit still wait on docs/POM_PENDING.md; data evidence and restore drill still wait on a human run.
- 2026-12-04: Owner lifted the `pom.xml` deny. Spotless fixed, ArchUnit tests added, PIT moved to pitest-maven (91 % incident, 90 % diagnosis), CI updated. `mvn -B -ntp verify` passed (737 unit, 12 integration). Failing: `check_quality.py` (7 data evidence files, need a human run), third-party scan (58, evidence-archive), 2 script tests. dependency-check and CI not run.
- 2026-12-04: Assessment 7: workflow literal check and per-run CI credentials, separate audit sink and volumes, post-deploy smoke result. No deployment was run, so no smoke result exists yet.
- 2026-12-04: Compose smoke now runs in-network (`docker-compose.smoke.yml`, `deploy_local.ps1 [-HostChecks]`). Not run against containers; `docker compose config` not run (permission). `cd-local.yml` runs the same checks as an in-cluster Job (`k8s/smoke/job.yaml`), not run on a cluster. `codegen/tests`: 128 pass, 1 fails (third-party secret scan).
- 2026-12-04: Rotation drill makes its Keycloak calls in-network (`scripts/secrets/kc_rotate.py`, service `drill`) and resumes after the database steps. `docker compose config -q` passes; not run against containers. `codegen/tests`: 130 pass, 1 fails (third-party scan: 58 hits in `evidence-archive`, 1 in a `codegen/tasks` file).
- 2026-12-04: Reviewed the 58 archive hits: 56 equal the SHA-256 of the file the manifest names; `2026-12-03-compose/MANIFEST.json` line 49 (`docs/evidence/secret-scan.md`) matches no current or archived copy found; line 4 is not a `sha256` field. Scanner unchanged; owner decision needed. The `drill` service now mounts `./.run/secrets` read-only as a directory.
- 2026-12-04: AWS emulator track (verdict 13): `infra/terraform/emulator` validates; pipeline, overlay, workflow and failure demo written but not run (DESIGNED-ONLY). `check_verdict13.py` passes. `codegen/tests`: third-party scan still fails (now also covers the archived logs; owner decision still needed). `check_docs.py`: 1 problem in `docs/SECRETS.md`. `checkov`, `docker compose config` and `bash -n` not run.
- 2026-12-05: Trivy containers take the optional corporate CA (`.run/corp-ca.pem`) and cache their database. Not run against containers.
- 2026-12-05: Reviewer pack (verdict 14) written; `RequestGuardFilter` added; three BDD outlines. `mvn test` passes. Not run: `mvn verify` (container tests) after the change, frontend tests (`npm ci` not permitted).
- 2026-12-05: Reviewer pack audit. Report files written after the entry above (surefire, failsafe summaries, JaCoCo, 21:05-21:30) show a full `mvn verify` with 0 failures, so the "not run: mvn verify" note is superseded. Frontend tests still not run (`npm` not permitted).
- 2026-12-05: Data design tests: docs/MIGRATIONS.md and ForwardFixMigrationIT, cache eviction and fallback counters, idle and statement timeouts. `mvn -B -ntp -q verify` passed. deploy_local.ps1 and cd-local.yml now generate the test index after a passing smoke run: not run against a stack.
