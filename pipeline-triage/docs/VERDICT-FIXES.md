# Verdict AI review: fixes (iteration 2)

| Finding | Fix | Task file |
|---|---|---|
| Exposed secrets (blocker) | env-driven credentials, runtime-built test fixtures, gitleaks in CI | codegen/tasks/verdict-1-security.md |
| Baseline/enhancement not declared (blocker) | BASELINE.md | done |
| Audit logging, CI security checks, threat protection | AuditLogger, CodeQL, dependency-check, Trivy, rate limit, headers | verdict-1-security.md |
| No React + BFF flow | frontend/ and bff/ | verdict-2-bff-frontend.md |
| No tenant handling, no managed service | tenant_id end-to-end, S3-compatible archive | verdict-3-cloud-tenant.md |

## Task 1: item -> file -> test
| Item | File | Test / check |
|---|---|---|
| Secrets | `infra/local/keycloak/triage-realm.json`, `docker-compose.yml`, `infra/terraform/**`, `infra/local/env.template`, deploy/up/smoke scripts | `python scripts/package_submission.py --dry-run`, gitleaks CI job |
| Fake test credentials | `LogRedactorTest`, `IngestionServiceTest`, `RemediationFlowIT` | the same tests |
| Audit logging | `triage-common/.../audit/AuditLogger.java`, `security/AuditFilter.java`, `ProblemSecurityHandler.java`, `CorrelationIdRecordInterceptor.java`, `GatewayAudit.java` | `SecurityConfigTest`, `AuditLoggerTest`, `GatewaySecurityTest` |
| CI security checks | `.github/workflows/ci.yml` | runs on push / pull request (not run locally) |
| Threat protection | gateway `application.yml`, both `SecurityConfig.java` | `GatewaySecurityTest`, `SecurityConfigTest` |
| Input validation | `@Valid` on every `@RequestBody` in the service controllers | `WebhookControllerTest`, `IncidentControllerTest`, `KnownFixControllerTest`, `RemediationControllerTest` |

## Task 1: verification (2026-11-30)
- `mvn -B -ntp -q verify`: passed (564 unit and integration tests, 0 failures, 0 skipped).
- `python scripts/package_submission.py --dry-run`: no secrets reported.
- Python tests (`codegen/tests`): 84 run, 1 skipped, passed.

## Task 1: open items
- gitleaks is not installed locally, so it was not run; the check here was a search for key patterns. The CI jobs have not run yet.
- `.env.example` cannot be read by the assistant: confirm it lists `TRIAGE_DEV_PASSWORD` and `TRIAGE_ORCHESTRATOR_SECRET` with `change-me` values.
- `codegen/prompts/17-m5-containers.md` and `codegen/tasks/heal-existing.md` still mention former dev-only defaults, and both folders are not edited without an explicit request. Git history keeps those values too.
- CI actions are pinned to version tags, not commit SHAs.

# Round 2 (2026-11-30)

| Finding | Fix | File | Test / check |
|---|---|---|---|
| A. Secret-looking literals | runtime-built test values; no MinIO password default in compose | `S3LogArchiveTest.java`, `LogRedactorTest.java`, gateway tests, `docker-compose.yml` | `package_submission.py --dry-run` |
| A. Smoke test credentials | environment, else `.env` | `scripts/smoke_test.py` | `scripts/test_bff_wiring.py` |
| B. BFF outside the build | root module `bff` | `pom.xml`, `bff/pom.xml` | `mvn verify` |
| B. Browser-held token | confidential client, server-side session, CSRF; PKCE code removed from React | `BffSecurityConfig.java`, `SessionAccessToken.java`, `frontend/src/api.ts`, realm `triage-bff` | `BffApiTest`, `api.test.ts` (not run) |
| B. No standard run path | compose, k8s, ingress, NetworkPolicy, Terraform, deploy scripts, Prometheus, smoke check | `docker-compose.yml`, `k8s/base`, `infra`, `scripts` | compose config, `kubectl kustomize` |
| C. Coverage gate | JaCoCo `check`, LINE >= 0.60 per module (already in the parent POM, now including bff) | `pom.xml` | `mvn verify` |
| C. CI gates | Trivy fs and dependency-check fail on HIGH/CRITICAL, ZAP baseline, docs and frontend jobs; gitleaks and CodeQL kept | `.github/workflows/ci.yml` | not run (no push) |
| C. Public-edge tests | problem+json at the gateway (404, 413); edge cases at ingestion | `EdgeProblems.java` | `PublicEdgeTest`, `GatewaySecurityTest` |
| C. Structured logs | ECS JSON with `correlationId`, `traceId`, `tenantId` | `TenantContext.java`, `SessionTenantFilter.java` | `StructuredLogTest` |
| C. Docs check | links, listed files, generated endpoint list | `scripts/check_docs.py`, `evidence.ps1` | `scripts/test_check_docs.py` |
| C. Test builders | `TestData` for ingestion, incident, remediation; parameterized edge tests | `*/src/test/**/TestData.java` | `PublicEdgeTest`, `IncidentDedupTest`, `RemediationPolicyEdgeTest` |
| D. Architecture evidence | ADRs, deployment, tuning, event guarantees, runbooks, backup CronJob, targets, plan, toolchain, board | `docs/`, `backlog/gen_board.py`, `k8s/base/postgres-backup.yaml` | checked against code; not exercised live |

## Round 2, second pass: remaining items
| Finding | Fix | File | Test / check |
|---|---|---|---|
| A. Placeholder values matched the secret search | `<change-me>` in the Terraform example | `infra/terraform/terraform.tfvars.example` | `package_submission.py --dry-run` |
| C. Test builders missing in five modules | `TestData` and parameterized edge tests | `*/src/test/**/TestData.java` | `EventJsonEdgeTest`, `RuleClassifierEdgeTest`, `NotificationEdgeTest`, `InternalHeaderEdgeTest`, `IncidentViewEdgeTest` |
| D. Shared database ADR incomplete | isolation, ownership, tenancy, backup, triggers and steps; server parameters | `docs/adr/ADR-0003-*.md`, `docs/DB_TUNING.md` | checked against migrations and `application.yml` |
| D. Targets in README differed from the problem statement | same targets | `README.md` | `check_docs.py` links |
| Positioning | statement, mapping table, not-done list | `README.md`, `docs/01`, `docs/03`, `docs/CLOUD_NATIVE.md`, ADR-0007 | none (text) |
| E. No managed cloud services | Terraform modules secrets, database, cache, object-store, monitoring; MSK documented as future work | `infra/terraform/aws/` | `evidence.ps1 -M5` -> `logs/terraform-validate.log` |
| E. No AWS deployment variant | kustomize overlay with ExternalSecrets and egress rules | `k8s/overlays/aws/` | `kubectl kustomize`, `scripts/test_aws_config.py` |
| E. No Terraform scanning | fmt, validate, tflint, checkov job | `.github/workflows/ci.yml` | not run (no push) |

## Round 2: verification (second pass)
- `mvn -B -ntp -q verify`: passed; 689 tests (663 unit, 7 integration, 19 BDD), lowest module coverage 89.2 %.
- `package_submission.py --dry-run`: no secrets reported. The secret search over the files matches only psql variables
  in `postgres-init.sql` and a concatenation of a runtime-built value in `IngestionServiceTest`.
- `logs/terraform-validate.log`: fmt, five modules, root and the AWS overlay render passed.

## Round 2: open items
- `terraform plan` was not run (it needs AWS credentials); nothing was applied. The positioning text therefore claims
  `validate` only.
- `kubectl apply --dry-run=client` passed for the local overlay. The AWS overlay was only rendered: its External Secrets
  resources need CRDs that no available cluster has.
- The k3s deploy of `evidence.ps1 -M5` stopped because `app.localhost` does not resolve. Add (as administrator) to the
  hosts file: `127.0.0.1 triage.localhost auth.localhost app.localhost jaeger.localhost`, then run it again. So there is
  no live deployment, smoke test or browser sign-in of the BFF path.
- Frontend: `npm ci`, 8 tests and the build passed inside Docker (`docker build --target test|build frontend`), not
  with a local npm.
- Not run: gitleaks (not installed), tflint, checkov, ZAP and the other CI jobs; `gen_endpoints.py` (PyYAML missing, so
  `check_docs.py` reports that one problem locally; `docs/ENDPOINTS.md` was edited by hand to match).
- `.env.example` was not read or changed: add `TRIAGE_BFF_CLIENT_SECRET` and `MINIO_ROOT_PASSWORD`
  (see `infra/local/env.template`). `up.ps1` and `up.sh` append random values to an `.env` that lacks them.
- An existing Keycloak database keeps the old realm: the client `triage-bff` appears only after a re-import.
- Known delivery gap: no outbox ([event guarantees](DELIVERY_SEMANTICS.md#known-gaps)).

# Round 3 (2026-12-01): documents, diagrams, configuration, static checks

| Finding | Fix | File | Test / check |
|---|---|---|---|
| Diagrams missing or unlike the deployment | C1 to C5 generated from code and manifests, every module covered | `scripts/gen_c4.py`, `docs/c4/` | `check_docs.py`, `test_check_docs.py` |
| Context relationships incomplete | Every context pair with implementing class; added the missing resolved-event and channel relations | `docs/02-domain-model.md` | link check |
| Outcomes, scope, traceability | Local versus cloud scope table; suite names in traceability | `docs/01-problem-statement.md` | link check |
| No solution targets or design index | Targets with evidence status, generated index, superseded decisions | `docs/SOLUTION.md`, `docs/design/` | `check_docs.py` |
| Pipeline: combined build, no manifest or contract gate | Split jobs, contract, manifests, local Terraform jobs, report artifacts, layer cache, path filter | `.github/workflows/ci.yml` | `test_hardening.py` |
| Deployment automatic, no rollback | Manual, environment-gated, rollout undo | `.github/workflows/cd-local.yml` | `test_hardening.py` |
| Containers: writable root, missing labels | Read-only root, drop ALL, no-new-privileges, limits, labels, numeric user | `*/Dockerfile`, `docker-compose.yml`, `k8s/base/` | `test_hardening.py`, compose config, kustomize |
| BFF and frontend without PDB or HPA | Added | `k8s/base/pdb.yaml`, `k8s/base/hpa.yaml` | `test_hardening.py` |
| Cross-cutting concerns undocumented | Concern to file table; no code deviation found | `docs/CROSS_CUTTING.md` | survey |
| Alerts without runbook link; no SLOs | `runbook_url` on all alerts; SLIs, dashboards, walkthrough | `triage-alerts.yml`, `docs/OBSERVABILITY.md` | `check_docs.py` |
| Test design | Risk to suite matrix | `docs/TEST_MATRIX.md` | link check |
| Cloud wording | Current versus future box and table | `README.md`, `docs/CLOUD_NATIVE.md` | review |
| Tool provenance | Direct versus emulated table | `docs/TOOLCHAIN.md` | review |
| Pipeline design document | Diagram, jobs, promotion, rollback | `docs/CI_CD.md` | link check |
| Audit: built classes missing from C3 | Unannotated chain, adapter and helper classes are components | `scripts/gen_c4.py`, `docs/c4/C3-*.md` | `test_check_docs.py` |
| Audit: gateway design showed no API | Route table from `application.yml` | `scripts/gen_c4.py`, `docs/design/api-gateway.md` | `test_check_docs.py` |
| Audit: pipeline gaps | CodeQL also scans TypeScript; frontend test report uploaded; tflint on the local Terraform | `.github/workflows/ci.yml`, `docs/CI_CD.md` | `test_hardening.py`, YAML parse |
| Audit: undeclared idempotency difference | `LogArchiveListener` listed as a deviation | `docs/CROSS_CUTTING.md` | review |
| Audit: stale wording | Test data builders and task map corrected | `docs/TEST_MATRIX.md`, `docs/TOOLCHAIN.md` | review |

## Round 3: verification and open items
- Passed: `check_docs.py`, `package_submission.py --dry-run`, `python -m pytest -q codegen/tests` (98 passed), `docker compose config -q`, `kubectl kustomize` of the local and AWS overlays. pytest and PyYAML were
  installed for the current user of Python 3.15 (`python -m pip install --user pytest pyyaml`).
- **Hardened containers.** Read-only root file systems, dropped capabilities and the new mounts can only be proven by a
  compose and k3s run (M5, M6). Whether such a run has happened since is recorded in the generated
  [live-run.md](evidence/live-run.md), not here.
- Not run: `kubectl apply --dry-run=client` on the changed manifests (not permitted in this session), kubeconform,
  hadolint, yamllint (not installed), Maven, image builds, the GitHub workflows.
- `scripts/test_secret_hygiene.py::test_env_example_holds_names_only` fails: `.env.example` holds values for password
  or secret keys. The file was not opened or changed. Replace it with `infra/local/env.template` before committing and
  rotate anything real that it held.
- Actions are pinned to version tags, not commit SHAs; base image tags are fixed but not pinned by digest.
- Terraform `fmt -check -recursive` and `validate` (local and AWS roots) passed in the audit; the three overlays
  render. tflint and checkov were not run (checkov was not attempted; tflint is not installed).
- The Mermaid render check was not run: 41 diagram blocks extract, but running a renderer was not permitted.
- No single recorded log follows one correlation id through all hops ([observability](OBSERVABILITY.md)).

# Round 4 (2026-12-01)

Static checks and targeted unit tests only: no deployment, image build or container was run.

| Finding | Fix | File | Test / check |
|---|---|---|---|
| A. Secret-like literals | scanner recognises code references; real fixtures built at run time; signer constants renamed; `--no-mask` refuses literals | `scripts/package_submission.py`, `SigV4Signer.java`, `BffSecurityTest.java`, `docs/SECRETS.md` | `scripts/test_secret_hygiene.py`, `codegen/tests/test_package.py` |
| B. BFF token source and routes | no-session assertion; generated route table | `BffTokenRelayE2ETest.java`, `docs/BFF_SESSION.md` | `scripts/gen_docs.py --check` |
| C. Container evidence | static report; seccomp and read-only root file system added in `k8s/base` (kafka, keycloak, s3-emulator: documented exception) | `scripts/check_containers.py`, `docs/evidence/container-hardening.md` | `scripts/test_round4.py`; trivy NOT RUN |
| D. Observability | alert unit tests, SLO burn-rate alerts, latency bucket, evidence matrix, runbook status | `infra/observability/prometheus/tests/alerts_test.yml`, `scripts/check_alerts.py` | promtool NOT RUN |
| E. Cross-cutting and patterns | generated table; pattern list limited to existing classes | `scripts/check_cross_cutting.py`, `docs/06-design-patterns.md` | `scripts/check_docs.py` |
| F. Planning | Epic > Feature > Story; estimates and execution history | `backlog/generate_backlog.py`, `docs/PLAN.md` | `scripts/gen_docs.py --check` |
| G. Architecture, data, domain | note, ADR-0010, boundary check, generated data document, outcomes copied from one source | `docs/ARCHITECTURE_NOTE.md`, `docs/DATA.md`, `scripts/check_boundaries.py` | `scripts/test_round4.py` |
| H. Testing guide | suites and coverage floor generated from the code | `docs/TESTING.md` | `scripts/gen_docs.py --check` |
| I. Cloud and delivery honesty | proof table per dependency; CI job table | `README.md`, `docs/CLOUD_NATIVE.md`, `docs/CI_CD.md` | actionlint NOT RUN |
| J. Provenance | document, packaged and linked | `docs/PROVENANCE.md` | `codegen/tests/test_package.py` |

## Round 4: open items
- `.env.example` holds values the hygiene test rejects (`scripts/test_secret_hygiene.py`,
  `test_env_example_holds_names_only` fails). The assistant may not read the file: copy `infra/local/env.template` over it.
- promtool, trivy and actionlint were not run. The new alerts, tests and manifest hardening are unproven at run time:
  run `python scripts/check_alerts.py` and redeploy locally.
- Third-party Compose services keep a writable root file system and capabilities (EXCEPTION in the report).

