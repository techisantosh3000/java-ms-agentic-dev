# Toolchain

## Used directly or emulated

| Tool or product | How it was used | Evidence |
|---|---|---|
| Claude Code | **Used directly**: code, tests, documents, fixes | `CLAUDE.md`, `.claude`, `codegen/usage.csv` |
| Antigravity advisor | **Used directly**: second-opinion review | [ANTIGRAVITY](ANTIGRAVITY.md) |
| Bodhi workflow builder | **Used directly**: workflow imported and run; run id recorded | [BODHI_WORKFLOW](BODHI_WORKFLOW.md), `bodhi/run-id.txt` |
| detect-secrets 1.5.0 | **Used directly**: independent secret scan of the files that are submitted, run locally with online verification off | `scripts/third_party_scan.py`, `codegen/tests/test_secret_scan_regression.py` |
| Slingshot | **Not used as a product**: a prompt plan in that style was written for this repository and run with Claude Code | `codegen/prompts` |
| Backlog.ai board | **Emulated locally**: `backlog/BOARD.md` is generated from `backlog/jira-import.csv` by `backlog/gen_board.py` | `backlog` |
| Jira | **Not reachable**: the CSV is an import file that was not imported | `backlog/jira-import.csv`, `backlog/BACKLOG.md` |

## Overview

| Tool | Used for | Evidence |
|---|---|---|
| Slingshot-style prompt plan | numbered, verifiable generation steps (prompt files written for this repository; not output of the Slingshot product) | `codegen/prompts`, `codegen/contract.md` |
| Claude Code | implementation, tests, fixes; skills and a test-runner subagent | `CLAUDE.md`, `.claude` |
| Antigravity advisor | second-opinion review | [ANTIGRAVITY](ANTIGRAVITY.md) |
| Backlog generator | epics, stories and tasks as Jira import (a script in this repository; Jira and Backlog.ai were not reachable) | `backlog/generate_backlog.py`, `backlog/jira-import.csv`, `backlog/BOARD.md` |
| Bodhi workflow | Gen AI triage workflow | [BODHI_WORKFLOW](BODHI_WORKFLOW.md), `bodhi/pipeline-failure-triage.workflow.json` |

## Prompt files, milestones and artifacts
| Prompt file | Milestone | Artifacts |
|---|---|---|
| `codegen/prompts/00-seed-build.md` | seed | repository skeleton, contract |
| `codegen/prompts/01-common-events.md` | M2 | `triage-common` events |
| `codegen/prompts/02-common-web-security.md` | M2 | `triage-common` web and security |
| `codegen/prompts/03-ingestion-domain.md` | M2 | ingestion domain |
| `codegen/prompts/04-ingestion-api.md` | M2 | ingestion API |
| `codegen/prompts/05-incident-domain.md` | M2 | incident domain |
| `codegen/prompts/06-incident-messaging.md` | M2 | incident messaging |
| `codegen/prompts/07-incident-web.md` | M2 | incident web |
| `codegen/prompts/08-diagnosis-chain.md` | M2 | diagnosis chain |
| `codegen/prompts/09-diagnosis-service.md` | M2 | diagnosis service |
| `codegen/prompts/10-remediation-domain.md` | M2 | remediation domain |
| `codegen/prompts/11-remediation-service.md` | M2 | remediation service |
| `codegen/prompts/12-notification.md` | M3 | `notification-service` |
| `codegen/prompts/13-gateway.md` | M2 | `api-gateway` |
| `codegen/prompts/14-m3-resilience.md` | M3 | retry, DLQ, circuit breakers |
| `codegen/prompts/15-m4-integration-tests.md` | M4 | integration tests (`*IT.java`) |
| `codegen/prompts/16-m4-bdd.md` | M4 | Cucumber features |
| `codegen/prompts/17-m5-containers.md` | M5 | Dockerfiles, `docker-compose.yml`, realm, smoke test |
| `codegen/prompts/18-m5-k8s-terraform-cicd.md` | M5 | `k8s`, `infra/terraform`, workflows |
| `codegen/prompts/19-m6-observability.md` | M6 | `infra/observability` |
| `codegen/prompts/20-docs-final.md` | M6 | `README.md`, `docs/07-architecture-final.md` |
| `codegen/tasks/fix-m4.md` | M4 | test fixes |
| `codegen/tasks/heal-existing.md` | M5-M6 | deployment fixes, evidence |
| `codegen/tasks/verdict-1-security.md` | review 1 | secrets, audit, CI checks |
| `codegen/tasks/verdict-2-bff-frontend.md` | review 1 | `bff`, `frontend` |
| `codegen/tasks/verdict-3-cloud-tenant.md` | review 1 | tenancy, object store |
| `codegen/tasks/verdict-4-round2.md` | review 2 | CI gates, public-edge tests, ADRs, runbooks, AWS Terraform and overlay |
| `codegen/tasks/verdict-5-secrets-bff.md` | review 2 | secret hygiene, BFF fixes |
| `codegen/tasks/verdict-6-missing-pieces.md` | review 3 | `scripts/gen_c4.py`, [C4](c4/README.md), [SOLUTION](SOLUTION.md), [CI_CD](CI_CD.md), hardening |
| `codegen/tasks/verdict-10-assessment5.md` | review 5 | secret scans, [context map](CONTEXT_MAP.md), [boundaries](BOUNDARIES.md), [audit](AUDIT.md), [internal access](INTERNAL_ACCESS.md), [deploy](DEPLOY.md), replayed workload, BFF session tests |
