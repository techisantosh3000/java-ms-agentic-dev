# Delivery pipeline

Workflows: `.github/workflows/ci.yml` (every push and pull request, except changes only under `logs/` or `dist/`) and
`.github/workflows/cd-local.yml` (manual). The workflows have not been run on GitHub as part of this round.

```mermaid
flowchart LR
  build[build: unit tests] --> integration[integration + coverage]
  build --> bffjob[bff tests]
  frontend[frontend test + build]
  integration & bffjob & frontend --> zap[zap-baseline]
  gates[contract, docs, manifests, terraform-local, terraform-aws, secrets-scan, codeql, dependency-check, trivy-fs, sbom]
  integration & bffjob & frontend & gates --> images[image-scan: build, Trivy scan, push from main]
  images -. manual dispatch, environment local-k3s .-> deploy[deploy to local k3s]
  deploy -- failure --> rollback[rollout undo]
```

## Pipeline execution evidence
CI runs are not available locally: no GitHub Actions run of these workflows is recorded in this repository, and none can
be produced from this machine. Nothing here stands in for one. When the workflow does run, it keeps its evidence as
downloadable artifacts:

| Artifact | Job | Content |
|---|---|---|
| `unit-test-reports` | `build` | surefire reports |
| `integration-reports` | `integration` | surefire and failsafe reports, JaCoCo coverage, Cucumber reports |

The `bff` and `frontend` jobs upload their own test reports. The local equivalents are listed
[below](#local-equivalents-and-evidence); the status of the latest local live run is in
[live-run.md](evidence/live-run.md).

## Jobs

| Job | What it does | Fails on |
|---|---|---|
| `build` | `mvn test`; uploads surefire reports | test failure |
| `integration` | `mvn verify` with Testcontainers; JaCoCo and Cucumber artifacts | test failure, coverage < 60 % |
| `quality` | `spotless:check`, `checkstyle:check`, `spotbugs:check`, ArchUnit tests, PIT; uploads the reports | a format or style violation, a broken architecture rule, a bug of priority Medium or higher, or a mutation score below the threshold |
| `bff` | BFF module and its dependencies | test failure |
| `frontend` | `npm ci`, tests, build; uploads the JUnit test report and the bundle (no coverage report) | test or build failure |
| `contract` | controllers against OpenAPI and the endpoint list; specs parse; step `contract-tests` runs the `*Contract*` tests | drift |
| `docs` | links, C4 coverage and freshness, runbook links, script tests | any problem |
| `manifests` | compose config, kubeconform on each overlay, hadolint | invalid manifest, hadolint error |
| `terraform-local`, `terraform-aws` | fmt, validate, tflint; checkov for AWS | format, validation or policy failure |
| `secrets-scan` | gitleaks over the history | a finding |
| `codeql` | static analysis, matrix: Java and TypeScript | analysis error; findings appear in code scanning |
| `dependency-check`, `trivy-fs` | dependency vulnerabilities; `dependency-check` has `continue-on-error: false` | HIGH or CRITICAL |
| `sbom` | CycloneDX bill of materials | generation failure |
| `image-scan` | matrix over all eight images with layer cache, Trivy image scan, push from `main` | HIGH or CRITICAL (fixable) |
| `zap-baseline` | OWASP ZAP against a compose stack | alert |
| `deploy` (`cd-local.yml`, manual only) | deploys to local k3s, then the in-cluster smoke Job: ports, `smoke_test.py`, traces; stores `evidence/deploy/smoke-<sha>.log` and uploads it even on failure | any check fails (the deployment is rolled back) |

Controls: workflow permissions default to `contents: read` (`security-events: write` and `packages: write` only on the
jobs that need them); concurrency groups; actions and tool images pinned to version tags (**not** to commit SHAs); no
secret values in the files.

Limits: the local Terraform root is not scanned by checkov; the frontend publishes no coverage report.

## Post-deploy smoke stage

| Stage | Local command | Evidence | Status |
|---|---|---|---|
| smoke after a Compose deployment | `.\scripts\deploy_local.ps1` | `evidence/deploy/smoke-<sha>.log` | not proven until a run writes the file |
| smoke after a k3s deployment (`cd-local.yml`) | `scripts/deploy-local.ps1` deploys; the workflow runs the smoke Job | the same path, uploaded as `deploy-smoke-<sha>` | DESIGNED ONLY (no run recorded) |

The Compose smoke runs inside the Compose network (`docker-compose.smoke.yml`), because host port forwarding on
Docker/Rancher Desktop for Windows is unreliable; CI runners do not have the issue. `-HostChecks` adds the host-based
checks for information. The k3s stage runs the same checks inside the cluster (`k8s/smoke/job.yaml`) and does not
check the ingress.

Format of the log: `docs/evidence/deploy-smoke.md`. `deploy_local.ps1` (underscore) is the Compose deployment with
the smoke test; `deploy-local.ps1` (hyphen) is the Kubernetes deployment.

## Delivered locally and designed for cloud
**Delivered locally**: the Maven build and tests, the contract tests, the image build, the deployment to local k3s by
script and the secret scan. Each has a local command and an evidence file or test in the table below.

**Designed for cloud, not run**: everything that needs GitHub Actions or a cloud account, namely the workflows
themselves, gitleaks, CodeQL, OWASP dependency-check, the SBOM job, ZAP, the push to ghcr.io and the AWS overlay.

## Local equivalents and evidence
No GitHub Actions run is recorded in this repository, so no job is proven **in CI**. Workflow lint:
`docs/evidence/actionlint.txt`.

| CI job | Local equivalent | Evidence artifact | Status |
|---|---|---|---|
| `build` | `mvn -B -ntp -q test` | `logs/m4-verify-20261201-1806.log` | LOCAL PROOF |
| `integration` | `mvn -B -ntp -q verify` | `logs/m4-verify-20261201-1806.log` | LOCAL PROOF |
| `bff` | `mvn -B -ntp -q -pl bff -am test` | `logs/m4-verify-20261201-1806.log` | LOCAL PROOF |
| `frontend` | `npm ci && npm test && npm run build` in `frontend` | none | DESIGNED ONLY |
| `contract` | `python scripts/gen_endpoints.py --check`; step `contract-tests`: `mvn -B -ntp -q test "-Dtest=*Contract*" "-Dsurefire.failIfNoSpecifiedTests=false"` | the `*ContractTest.java` classes (run locally; no committed log) | DESIGNED ONLY (CI) |
| `docs` | `python scripts/check_docs.py` | none | DESIGNED ONLY (CI) |
| `manifests` | `kubectl kustomize k8s/overlays/local` | `logs/m5-deploy-20261130-1842.log` (dry run) | LOCAL PROOF (render only) |
| `terraform-local` | `terraform -chdir=infra/terraform validate` | `logs/m5-deploy-20261127-1453.log` (apply, not the CI checks) | LOCAL PROOF (apply) |
| `terraform-aws` | `terraform -chdir=infra/terraform/aws validate` | `logs/terraform-validate.log` | DESIGNED ONLY (never applied) |
| `secrets-scan` | `python scripts/secret_scan_evidence.py` | `docs/evidence/secret-scan.md` | LOCAL PROOF (built-in rules); gitleaks DESIGNED ONLY |
| `codeql` | none | none | DESIGNED ONLY |
| `dependency-check` | `scripts/quality.ps1 -DependencyCheck` (first run downloads the NVD data) | none: not run | DESIGNED ONLY |
| `quality` | `scripts/quality.ps1` or `scripts/quality.sh` | evidence/quality/summary.txt and one log per gate (see [code quality](CODE_QUALITY.md) for the last result) | LOCAL PROOF (Maven goals); DESIGNED ONLY (CI) |
| `trivy-fs` | `python scripts/check_containers.py` | `docs/evidence/trivy-fs.txt` | DESIGNED ONLY (see the file) |
| `sbom` | none | none | DESIGNED ONLY |
| `image-scan` | `docker compose build` (build only) | `logs/m5-deploy-20261127-1453.log` (build only) | LOCAL PROOF (build only) |
| `zap-baseline` | none | none | DESIGNED ONLY |
| deploy (`cd-local.yml`) | `scripts/deploy-local.ps1` | `logs/m5-deploy-20261127-1453.log` | LOCAL PROOF (script, not the workflow) |

## Promotion

| Stage | How | Runs where | Gate |
|---|---|---|---|
| dev | `scripts/up.ps1` (compose) | developer machine | tests, smoke test |
| local k3s | `scripts/deploy-local.ps1` (default), or the CD workflow with a self-hosted runner | Rancher Desktop | CI green; environment approval for the workflow |
| AWS overlay | `infra/terraform/aws`, `k8s/overlays/aws` | **not applied** | designed and validated only |

The CD job needs a self-hosted runner (`self-hosted, windows, rancher`) on a private repository, and reviewers
configured on the `local-k3s` environment (a repository setting, not stored in code).

## Rollback

- Automatic: if the CD job fails after the apply step, it runs `kubectl rollout undo` for each application Deployment.
- Manual: `kubectl --context rancher-desktop -n triage rollout undo deployment/<service>`, or dispatch the CD workflow
  with the previous commit SHA. See the [runbook](RUNBOOKS.md#rollback).
- Database migrations are not reverted: keep Flyway migrations backward compatible.

## Gate settings
Spotless, Checkstyle, SpotBugs, dependency-check, PIT and ArchUnit are configured in the parent `pom.xml`
([code quality](CODE_QUALITY.md)). The `pom.xml` default for dependency-check is CVSS 9; CI and the local scripts pass
the stricter 7.

## AWS emulator track

`scripts/emulator_pipeline.ps1` (local) and `.github/workflows/emulator-pipeline.yml` (manual) build, test, scan with trivy before any push, deploy with Compose and smoke test against a local AWS emulator. `ci.yml` is unchanged by this track. Status: DESIGNED-ONLY until logs exist under `evidence/emulator/`; no AWS account is used. Commands, limits and the resource table: [README, AWS emulator IaC](../README.md#aws-emulator-iac).

## Trivy behind a corporate proxy

A TLS-inspecting proxy makes the Trivy container fail to download its database (`x509: certificate signed by unknown authority`): Windows trusts the corporate CA, the container does not. Run this once:

```powershell
.\scripts\export_corp_ca.ps1
```

It exports only public CA certificates (no private keys) to `.run/corp-ca.pem`, which is gitignored and never packaged. When the file exists, the emulator pipeline and `ci.yml` mount it read-only into the Trivy container and set `SSL_CERT_FILE`; public roots stay trusted. Certificate verification stays on. Without the file no certificate setting changes. The database is cached in the `trivy-cache` Docker volume. Run the export again if the corporate CA changes.
