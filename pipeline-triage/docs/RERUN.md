# Re-run M2 to M6 from scratch (one command, fewer manual fixes)

All fixes found so far are baked in: prompts, `CLAUDE.md`, gate skill and scripts (see `docs/LESSONS.md`). Claude and Antigravity run independently: Claude builds, Antigravity only reviews files.

## Quick paths
| Situation | One command (normal PowerShell window, repo folder) |
|---|---|
| Existing deployment, bring it up to date and prove it | `.\scripts\heal.ps1` |
| Fresh run of everything | `.\scripts\reset-for-rerun.ps1 -Apply` then `.\scripts\run-all.ps1` |
| Something feels off | `.\scripts\doctor.ps1 -Fix` (repairs encoding, `.env`, starts Rancher Desktop, tells you the next command) |

Install an update zip with: `Expand-Archive -Path <zip> -DestinationPath . -Force` then `.\scripts\doctor.ps1 -Fix`. `apply-permissions.ps1` is no longer needed: the runner carries the allowed commands.

## 0. One-time (5 minutes)
```powershell
git add -A; git commit -m "Apply lessons"                  # keep your current state safe
.\scripts\preflight.ps1                                   # machine check
```
Start Rancher Desktop (dockerd engine, 8 GB or more), wait until `docker ps` and `kubectl get nodes` work.

## 1. Clean start on a new branch
```powershell
git switch -c rerun-1
.\scripts\reset-for-rerun.ps1            # dry run: lists what would be removed
.\scripts\reset-for-rerun.ps1 -Apply     # removes generated code and run state, keeps docs, codegen, scripts, skills
```
Your previous work stays on its old branch. Nothing is deleted outside git-tracked generated paths.

## 2. Run everything
```powershell
.\scripts\run-all.ps1 -BudgetUsd 3
```
What it does, in order, with a transcript in `logs\run-all-<timestamp>.log`:

| Stage | Claude steps | Then |
|---|---|---|
| M2 | 00 to 13 (build, common, 5 services, gateway) | gate M2 |
| M3 | 14 (Kafka retry, DLQ, resilience) | gate M3 |
| M4 | 15, 16 (integration tests, BDD) | `evidence.ps1 -M4` (full `mvn verify`), gate M4 |
| M5 | 17, 18 (containers, k3s, Terraform, CI/CD) | `evidence.ps1 -M5` (image check, deploy, smoke test), gate M5 |
| M6 | 19 (observability) | compose up, `evidence.ps1 -M6` (targets, smoke, Jaeger trace), gate M6 |
| DOCS | 20 (README, architecture doc) | usage report in `logs\usage-report.txt` |

- A gate with failures gets **one automatic Claude fix attempt**, then the gate and evidence run again. Use `-NoAutoFix` to disable.
- It stops at the first failing stage and tells you the resume command: `.\scripts\run-all.ps1 -FromStage M4`. Finished steps are skipped (`codegen\state.json`).
- Before M6 it scales the k3s workloads to 0 so compose and k3s never compete for memory.

## 3. Use the result
```powershell
.\scripts\explorer.ps1        # Swagger explorer at http://localhost:8088/api-explorer/index.html, sign in, try endpoints
```
All URLs, credentials and the endpoint table: `docs/ENDPOINTS.md`.

## 4. Antigravity runs separately
`agy` never edits files and is not called by `run-all.ps1`. Open it any time in the repo root and use the prompts in `docs/ANTIGRAVITY.md` to review `docs/checkpoints/*.md`, `docs/LESSONS.md` and the logs. Hand fixes back with `.\codegen\run-claude.ps1 -Task "..."`. Both tools share state only through files: `docs/STATUS.md`, `AGENTS.md`, `CLAUDE.md`, `docs/LESSONS.md`.

## Token notes
Expect the earlier cost per step again (see `.\codegen\run-claude.ps1 -Report` on the old branch). `-BudgetUsd` caps each Claude call; the auto-fix attempt is the only extra spend, and only when a gate fails.

## Package for evaluation (Verdict AI)
```powershell
python scripts\package_submission.py                                   # dry run first: add --dry-run to see what goes in
python scripts\package_submission.py --bodhi <workflow-export-file> --run-id <bodhi-run-id>   # when you have the Bodhi artefact
```
Writes `dist\pipeline-triage-submission-<date>.zip`: one zip, under 20 MB, no `target/`, `node_modules`, `.env` or tfstate, newest M5 and M6 evidence logs, a token-usage report and a generated `SUBMISSION.md` that maps M1 to M6 to files and lists anything missing. It refuses to zip if it finds a real API key or private key.
