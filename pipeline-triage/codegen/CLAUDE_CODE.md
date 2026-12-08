# Generate, fix, test and run with Claude Code (Windows + Rancher Desktop)

Everything runs locally except the model: Claude Code in the cloud, the app on Rancher Desktop (Compose and k3s). No Docker Desktop, AWS or GCP.

## 1. One-time setup (you already have Java 21, Maven, Python, Git)
```powershell
irm https://claude.ai/install.ps1 | iex      # Claude Code; open a NEW terminal afterwards
winget install Hashicorp.Terraform           # only needed from step 18
cd C:\path\to\pipeline-triage
claude                                       # log in once, then /exit
powershell -File scripts\preflight.ps1       # read-only check: tools, engine, kube context, disk, RAM, ports
```
Rancher Desktop → Preferences:
- **Container Engine = dockerd (moby)**: `docker`, `docker compose` and Testcontainers work, and k3s sees locally built images.
- **Virtual Machine memory ~8 GB** (6 GB if your PC has 16 GB).
- **Kubernetes:** enable it only from M5 (step 18) to save RAM.

## 2. What Claude Code gets from this repo (loaded automatically)
| File | Purpose |
|---|---|
| `CLAUDE.md` | Project rules, commands, constraints (short on purpose: it loads every session) |
| `.claude/skills/*` (7) | `codegen-step`, `fix-failing-tests`, `add-endpoint`, `add-kafka-consumer`, `local-stack`, `k8s-local-deploy`, `milestone-gate`. Only their one-line descriptions use context until one is used |
| `.claude/agents/test-runner.md` | Haiku subagent that runs builds and tests and returns a ≤25-line failure summary, so long Maven output never enters the main context |
| `.claude/settings.json` | Pre-approved: mvn, docker compose, read-only kubectl, terraform validate/plan, git read. Denied: `.env`, tfvars, POM edits, push, prune, destroy, delete. Read hook + status line |
| `.claude/hooks/guard_read.py` | Blocks reading `target/`, `.git/`, logs and files over 200 KB (surefire reports allowed) |
| `.mcp.json` | Context7 (current library docs), to avoid guessing Spring/Testcontainers APIs |

## 3. Generate the code (steps 00–20)
```powershell
.\codegen\run-claude.ps1                  # all pending steps; resumable; one git commit per step
.\codegen\run-claude.ps1 -Only 07 -Force  # redo one step
.\codegen\run-claude.ps1 -Model opus      # override every step's model
.\codegen\run-claude.ps1 -BudgetUsd 3     # per-call spend cap (API billing)
.\codegen\run-claude.ps1 -Report          # tokens + cost per step
```
- **Models per step**, set by the `model:` line in each prompt: Sonnet by default; Opus for 07 (security tests), 13 (reactive gateway) and 15 (Testcontainers), where failed repair loops would cost more tokens than Opus does.
- Each step runs `/codegen-step NN` in a fresh session.
- The runner then runs the step's verify command **itself**. If it fails, it resumes the same session with only the error lines, up to 2 rounds.

## 4. Fix bugs and test
```powershell
.\codegen\run-claude.ps1 -Task "resolve returns 500 for unknown id; must be 404 problem+json" -Verify "mvn -B -ntp -q -pl incident-service -am test"
```
Interactive: run `claude`, then for example `/fix-failing-tests incident-service`, `/add-endpoint ...`, `/milestone-gate M2`.

## 5. Run locally
| What | Command | URLs |
|---|---|---|
| Compose (from step 17) | `.\scripts\up.ps1` (or `/local-stack`) | gateway :8080, Keycloak :8180, Jaeger :16686 |
| Kubernetes on k3s (from step 18, M5) | `.\scripts\deploy-local.ps1` (or `/k8s-local-deploy`) | http://triage.localhost, http://auth.localhost, http://jaeger.localhost |
| Remove from k3s | `.\scripts\undeploy-local.ps1` (keeps data; `-Purge` deletes it) | |

CI (`.github/workflows/ci.yml`) builds, tests, scans and pushes images to GHCR. CD to your laptop is `deploy-local.ps1`. `cd-local.yml` is an optional self-hosted-runner workflow that needs your org's approval.

## 6. Token usage
| Where | How |
|---|---|
| Per step / task | `codegen\usage.csv` and `-Report` (tokens in/out, cache read/write, cost estimate, turns, verified) |
| Live in a session | Status line shows model · cost · context %; `/usage`, `/context` |
| All sessions on this PC | `npx ccusage@latest daily` (needs Node.js) |

Tips:
- Keep sessions short (`/clear` between unrelated tasks).
- Let the `test-runner` subagent run builds.
- Use Opus only where the step's model says so.

## 7. Disk (~15 GB free)
- Rough footprint: tools + Maven repo ~3.5 GB, build output ~0.5 GB, Rancher VM + images ~5–6 GB.
- Images built for Compose are reused by k3s, because both use moby.
- Start only the services you need. Run `mvn clean` in modules you're not working on.
- Remove old images yourself: `docker image prune`.

## 8. Jira
Not reachable for now. The backlog is `backlog/jira-import.csv` (Jira CSV importer) and `backlog/BACKLOG.md`. When Jira access returns, add an Atlassian MCP server (`mcp-atlassian` supports Cloud and Data Center) to `.mcp.json`.
