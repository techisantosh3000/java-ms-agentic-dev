# Pipeline Failure Triage Platform

AI-assisted triage for data-pipeline failures. It turns failed Airflow, ADF and Databricks runs into de-duplicated, diagnosed and safely remediated incidents, built as event-driven Java microservices.

**Reviewers: start at [docs/REVIEWER.md](docs/REVIEWER.md).** It separates what is demonstrated from what is a design target, and links every claim to its evidence file.

| | |
|---|---|
| **Stack** | Java 21 · Spring Boot 3.5 · Spring Cloud Gateway · Kafka · PostgreSQL · Redis · Keycloak · Resilience4j · Prometheus/Grafana · Jaeger · React UI behind a Spring BFF |
| **Runtime** | Windows + Rancher Desktop (dockerd + local k3s). No cloud account needed |
| **Cloud scope** | AWS paths run only against the official AWS emulator, provisioned by Terraform. Label: EMULATOR. Nothing runs on real AWS |
| **Labels used everywhere** | LOCAL (runs on this machine) · EMULATOR (runs against the AWS emulator) · DESIGNED-ONLY (documented, not executed) |
| **Status** | [docs/STATUS.md](docs/STATUS.md) · [VERDICT-TRACKER.md](VERDICT-TRACKER.md) |
| **Setup details** | [SETUP.md](SETUP.md) · [docs/LESSONS.md](docs/LESSONS.md) |

---

## 1. What it does

1. **Ingests** failure webhooks from any orchestrator and normalises them into one event.
2. **De-duplicates** repeats into one incident, using an error fingerprint of pipeline, task and normalised error.
3. **Diagnoses** the root cause with a chain: known fix → regex rules → LLM (optional, behind a circuit breaker) → fallback.
4. **Remediates** safely: auto-retry only for `TRANSIENT_INFRA` or `UPSTREAM_DELAY` with confidence of 0.80 or more; everything else needs an engineer's approval.
5. **Notifies** Slack, Teams or a log channel.

Users: on-call engineers (viewer, engineer roles), operators and administrators (admin role). Roles and the access matrix: [docs/05-security.md](docs/05-security.md).

### Success outcomes

| Outcome | Design target (not measured) |
|---|---|
| Mean time to diagnose | under 2 minutes |
| Alerts per upstream outage | 1 incident |
| Transient failures auto-resolved | 70 percent or more |
| Diagnosis accuracy | 80 percent or more |

Measured results come only from a seeded synthetic workload (LOCAL) and are written to `docs/evidence/outcomes.md` by the command in section 9. This README quotes no measured number; open that file for them. If the file does not exist, the measurement has not been run.

---

## 2. Architecture

```mermaid
flowchart LR
  subgraph EXT[External]
    ORCH[Orchestrators]
    ENG[Engineers via browser]
    CHAT[Slack / Teams]
  end
  subgraph PLATFORM[Triage platform]
    UI[React UI] --> BFF[Spring BFF<br/>server-side session]
    BFF --> GW
    GW[API Gateway :8080<br/>JWT, routing, rate limit]
    ING[Ingestion :8081]
    K[(Kafka<br/>6 topics + DLQs)]
    INC[Incident :8082]
    DIA[Diagnosis :8083]
    REM[Remediation :8084]
    NOT[Notification :8085]
    PG[(PostgreSQL)]
    RD[(Redis)]
    KC[Keycloak :8180]
  end
  ORCH -- webhooks --> GW
  ENG --> UI
  GW --> ING & INC & DIA & REM
  GW -. JWKS .-> KC
  ING --> K
  K <--> INC & DIA & REM
  K --> NOT
  INC & DIA & REM & NOT --> PG
  ING & DIA --> RD
  REM -- retry run --> ORCH
  NOT --> CHAT
```

More views: [C4 architecture](docs/03-c4-architecture.md) · [domain model](docs/02-domain-model.md) · [data and storage](docs/04-data-storage.md) · [security](docs/05-security.md) · [design patterns](docs/06-design-patterns.md) · [generated graphs](docs/graph). APIs: `api/openapi/` (REST) and `api/asyncapi/` (Kafka topics).

---

## 3. Prerequisites

| Tool | Version | Install (PowerShell) |
|---|---|---|
| JDK | 21 | `winget install EclipseAdoptium.Temurin.21.JDK` |
| Maven | 3.9+ | `winget install Apache.Maven` |
| Python | 3.10+ | `winget install Python.Python.3.12` |
| Git for Windows | any | `winget install Git.Git` |
| Rancher Desktop | latest | https://rancherdesktop.io (engine `dockerd (moby)`, VM memory 8 GB, Kubernetes enabled for the k3s path) |
| Terraform | 1.6+ | `winget install Hashicorp.Terraform` |
| Claude Code | latest | `irm https://claude.ai/install.ps1 \| iex` (only to run the build tasks) |

About 15 GB of free disk is needed. Check the machine (read-only), then repair what can be repaired:

```powershell
powershell -File scripts\preflight.ps1
.\scripts\doctor.ps1            # check only
.\scripts\doctor.ps1 -Fix       # also repair what is safe to repair
python scripts\guard.py --phase local     # refuses to continue if disk or memory are too low
```

---

## 4. Quick start (first run on a new machine)

```powershell
cd <repo root>

# 1. Generate this machine's credentials (written to .run\secrets, git-ignored, never committed)
python scripts\secrets\triage_secrets.py init

# 2. Build and run every test and quality gate
mvn -B -ntp clean verify

# 3. Start the stack, wait until healthy, run the smoke, port and trace checks
.\scripts\deploy_local.ps1
```

`deploy_local.ps1` writes `evidence\deploy\smoke-<commit>.log` with a final `RESULT: PASS` or `RESULT: FAIL` line. That file exists only when a run produced it.

Manual equivalent:

```powershell
docker compose up -d --build --wait
docker compose ps
python scripts\check_ports.py --wait 180
python scripts\smoke_test.py
python scripts\check_traces.py
```

| What | Where |
|---|---|
| Gateway | http://localhost:8080 |
| Keycloak | http://localhost:8180 |
| Jaeger traces | http://localhost:16686 |
| Prometheus / Grafana | http://localhost:9090 · http://localhost:3000 |
| API explorer (Swagger UI with login) | `.\scripts\explorer.ps1`, then http://localhost:8088/api-explorer/index.html |
| All URLs, dev logins, endpoint table | [docs/ENDPOINTS.md](docs/ENDPOINTS.md) |

Stop and reset:

```powershell
docker compose stop                      # keep data
docker compose down -v                   # delete containers and volumes
python scripts\secrets\triage_secrets.py init   # REQUIRED after down -v: volumes and secrets must be recreated together
```

A stale database volume plus freshly generated credentials fails with "authentication failed". Always recreate both together.

Windows note: on some Rancher setups host port forwarding drops connections while the containers are healthy. The smoke test therefore also runs inside the Compose network ([docs/CI_CD.md](docs/CI_CD.md)).

---

## 5. Build, test and quality gates

| Kind | Command | Report |
|---|---|---|
| Unit and slice tests (no Docker) | `mvn -B -ntp -q test` | `<module>/target/surefire-reports/` |
| Full verification: integration tests (Testcontainers), BDD, coverage gate and static analysis | `mvn -B -ntp clean verify` | `<module>/target/site/jacoco/index.html` |
| One module and what it depends on | `mvn -B -ntp -pl incident-service -am verify` | same |
| Auto-fix formatting | `mvn -B -ntp spotless:apply` | |
| BDD (Cucumber, tagged by story) | part of `mvn test` | `<module>/target/cucumber-report.html` |

Always use `clean verify`. A stale `target\` folder makes SpotBugs report "No files to analyze".

`verify` runs Spotless, Checkstyle (line length 120), SpotBugs, the OWASP dependency check, ArchUnit architecture rules, mutation testing and the JaCoCo coverage gate. Details and the test strategy: [docs/TESTING.md](docs/TESTING.md). The latest results index is `docs/evidence/test-index.md`, generated by:

```powershell
python scripts\gen_test_index.py
```

Optional: set `NVD_API_KEY` in your shell for a faster vulnerability database download.

### Live evidence per milestone

```powershell
.\scripts\evidence.ps1 -M4                     # full verify               -> logs\m4-verify-<ts>.log
.\scripts\evidence.ps1 -M5                     # deploy to k3s + smoke      -> logs\m5-deploy-<ts>.log
.\scripts\evidence.ps1 -M6                     # Prometheus + smoke + trace -> logs\m6-live-<ts>.log
.\scripts\gate.ps1 M4                          # milestone gate report      -> docs\checkpoints\M4.md
```

---

## 6. Secrets: how credentials are handled

No credential is committed. Every value is generated per machine or per CI run and delivered as a file or environment variable.

```powershell
python scripts\secrets\triage_secrets.py --help      # init, list, verify, rotate
python scripts\secrets\triage_secrets.py init        # create .run\secrets
python scripts\secrets\triage_secrets.py list        # names only, never values
python scripts\secrets\triage_secrets.py verify      # every required secret exists and is strong enough
```

Services read secrets through Spring's config tree (`spring.config.import=optional:configtree:/run/secrets/`). A startup validator rejects weak values.

Checks that must pass before any commit or upload:

```powershell
python scripts\check_workflows.py            # no literal credential in workflows, CI scripts, compose files, realm JSON
python scripts\check_secret_scope.py         # each secret is mounted only where it is needed
python scripts\secret_scan_evidence.py       # scans the tree for secret-like literals
python scripts\third_party_scan.py           # detect-secrets scan (exit 0 clean, 1 findings, 2 tool missing)
python scripts\redact_logs.py                # masks long identifiers in evidence logs (idempotent)
```

Rotation, access matrix, and which paths are demonstrated or designed-only: [docs/SECRETS.md](docs/SECRETS.md). Audit log stream and its dedicated sink: [docs/AUDIT.md](docs/AUDIT.md).

---

## 7. Local Kubernetes (k3s)

```powershell
.\scripts\deploy-local.ps1                   # build, Terraform, kubectl apply, smoke test on k3s
kubectl -n triage get pods
kubectl -n triage logs deploy/<service>
.\scripts\undeploy-local.ps1                 # remove the deployment
```

Hosts: http://triage.localhost, http://auth.localhost, http://jaeger.localhost.

---

## 8. AWS emulator IaC (EMULATOR)

The programme accepts an AWS emulator provisioned through Terraform. This project uses the official AWS emulator as a Docker image. It listens on `https://127.0.0.1:9297`, keeps state in memory (lost on stop), does not evaluate IAM policies, and uses one account and region.

```powershell
.\scripts\emulator.ps1 build                 # build the image (downloads a package, needs network)
.\scripts\emulator.ps1 start
.\scripts\emulator.ps1 health
. .\scripts\emulator-env.ps1                 # DOT-SOURCE: points the AWS tools at the emulator in this shell
python scripts\emulator_probe.py             # which services Terraform can really create -> docs\emulator\PROBE.md
.\scripts\emulator_pipeline.ps1              # guard, start, terraform apply, seed secrets, test, build, scan, deploy, smoke, stop
.\scripts\emulator.ps1 stop
```

Behind a TLS-inspecting corporate proxy, the Trivy container needs the corporate CA once. Public certificates only, never disabled verification:

```powershell
.\scripts\export_corp_ca.ps1                 # writes .run\corp-ca.pem (git-ignored)
```

What is demonstrated, emulated and designed-only: [docs/CLOUD_NATIVE.md](docs/CLOUD_NATIVE.md) and [docs/emulator/START-HERE.md](docs/emulator/START-HERE.md). Terraform state is local on purpose for the emulator path.

---

## 9. Measured outcomes (LOCAL, seeded)

Needs the Compose stack running (section 4).

```powershell
python scripts\measure_outcomes.py --seed 42 --failures 200
```

Writes `docs/evidence/outcomes.md` and a JSON file beside it. The script exits with an error if the stack is down and never invents a number.

---

## 10. Submission package

```powershell
python scripts\prepush_check.py              # what would be committed; blocks big files, state files, secrets
python scripts\package_submission.py         # builds dist\pipeline-triage-submission-<date>.zip (limit 20 MB)
python scripts\package_submission.py --out dist\my.zip --max-mb 20
```

The packager masks secret-like literals in the zipped copy only (sources are never modified), then audits the zip and scans it independently. It refuses and deletes the zip if anything secret-like remains, and prints the file and line.

If it refuses on `traceId` or `correlationId` values in `logs\`, those are request identifiers, not credentials. Blank them and rebuild:

```powershell
Get-ChildItem logs\*.log | % { (Get-Content $_ -Raw) -replace '("(?:traceId|correlationId)":")[^"]+','${1}<id>' | Set-Content $_ -NoNewline -Encoding UTF8 }
python scripts\package_submission.py
```

Upload only a zip that the packager produced with a clean scan.

---

## 11. Maintenance

| Need | Command |
|---|---|
| Free disk and pause the environment (removes compose stacks, volumes, k3s project namespaces, unused images; records where you stopped in `.run\PAUSE-STATE.txt`) | `.\scripts\pause_env.ps1` |
| Re-run M2 to M6 end to end (resumable) | `.\scripts\run-all.ps1` · `.\scripts\run-all.ps1 -FromStage M4` · see [docs/RERUN.md](docs/RERUN.md) |
| Bring an existing deployment up to date | `.\scripts\heal.ps1` |
| Regenerate the endpoint table, check it is current | `python scripts\gen_endpoints.py` · `python scripts\gen_endpoints.py --check` |
| Regenerate repository graphs | `python scripts\gen_repo_graph.py` |
| Check images and ports | `python scripts\check_images.py --offline` · `python scripts\check_ports.py 8080 8180` |
| Check metrics targets, credentials, traces | `python scripts\check_targets.py` · `python scripts\check_credentials.py` · `python scripts\check_traces.py` |
| Run the Python tests | `python -m pytest -q codegen/tests` |

Never run `docker system prune`, `docker volume rm`, `terraform destroy` or `kubectl delete` through the AI tools; those are denied in `.claude/settings.json`. Run them yourself when you mean to.

---

## 12. How the code was built (AI toolchain)

| Tool | Role | Status |
|---|---|---|
| Claude Code | The only writer. Runs task files, verifies independently, logs tokens and cost | Used directly |
| Antigravity CLI (`agy`) | Read-only advisor and reviewer | Used directly |
| Slingshot | Planning and prompt packs | Emulated locally: prompt packs in `codegen/prompts/`, generators in `backlog/`. No product export is available |
| Backlog.ai / Jira | Backlog | Emulated locally: `backlog/jira-import.csv` is ready for import. No product export is available |

The exact files behind each row, and what a real export would add: [docs/TOOLING_EVIDENCE.md](docs/TOOLING_EVIDENCE.md) and `docs/evidence/tools/README.md`.

Run a task with Claude Code (one writer, independent verification, cost logged):

```powershell
.\codegen\run-claude.ps1 -Model sonnet -BudgetUsd 5 -TaskFile codegen\tasks\<task>.md -Verify "python -m pytest -q codegen/tests"
.\codegen\run-claude.ps1 -Task "<precise change>" -Verify "mvn -B -ntp -q -pl <module> -am test"
.\codegen\run-claude.ps1 -Only 14                 # one numbered build step
.\codegen\run-claude.ps1 -From 15                 # continue from a step
.\codegen\run-claude.ps1 -Report                  # tokens and cost per step
.\scripts\allow-pom.ps1                           # lift the pom.xml edit deny for a quality run
.\scripts\allow-pom.ps1 -Restore                  # put it back
```

Task files live in `codegen/tasks/`. The runner accepts a step only if Claude reported no error, changed files, and the verify command passes when the runner runs it independently. Token log: `codegen/usage.csv`.

---

## 13. Repository map

```text
├── README.md · SETUP.md · VERDICT-TRACKER.md · AGENTS.md · CLAUDE.md
├── api/                 openapi/ (REST) and asyncapi/ (Kafka)
├── backlog/             generated backlog, Jira import CSV
├── codegen/             run-claude.ps1, prompts/, tasks/, tests/, contract.md
├── docs/                design docs, REVIEWER.md, SECRETS.md, AUDIT.md, TESTING.md, CI_CD.md,
│   │                    CLOUD_NATIVE.md, DB_TUNING.md, MIGRATIONS.md, RISKS.md, FAILURE_WALKTHROUGH.md
│   ├── evidence/        generated evidence: test index, data plans, deploy smoke, outcomes
│   └── emulator/ aws/   emulator probe and designed-only AWS notes
├── infra/               local/ (Postgres init, Keycloak realm), terraform/, emulator/, observability/
├── k8s/                 kustomize base and local overlay
├── scripts/             every command in this README
├── .github/workflows/   ci.yml, cd-local.yml
├── triage-common/       shared library: events, topics, security, error model
├── ingestion-service/ incident-service/ diagnosis-service/ remediation-service/ notification-service/
├── api-gateway/         Spring Cloud Gateway
├── bff/ frontend/       Spring BFF and React UI
└── docker-compose.yml   local stack
```

Folders `logs/`, `target/`, `.run/` and `dist/` are generated and git-ignored.

---

## 14. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| "authentication failed" from a service at startup | Old database volume with new credentials | `docker compose down -v`, `triage_secrets.py init`, `docker compose up -d --wait` |
| Smoke fails with connection reset but containers are healthy | Host port forwarding on Rancher/Windows | Run checks inside the Compose network (`deploy_local.ps1` does) |
| SpotBugs "No files to analyze" | Stale `target\` | Use `mvn clean verify` |
| Checkstyle line length error | Line over 120 characters | `mvn spotless:apply`, then wrap by hand |
| Trivy "certificate signed by unknown authority" | TLS-inspecting corporate proxy | `.\scripts\export_corp_ca.ps1`, rerun the scan |
| Packager refuses: "long token-like literal" | Request ids in logs | Section 10 |
| `docker` hangs | Rancher backend unresponsive | Start Rancher Desktop, wait, run `.\scripts\doctor.ps1 -Fix` |
| Not enough disk | Images and volumes | `.\scripts\pause_env.ps1`, then compact the VHDX |

Every past problem and the rule that now prevents it: [docs/LESSONS.md](docs/LESSONS.md).

---

*Third-party components and the internal-use notice: [LICENSE.md](LICENSE.md).*
