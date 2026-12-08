# Tooling evidence

| Tool | Status | Evidence in the repository |
|---|---|---|
| Claude Code | used directly | `codegen/prompts/`, `codegen/claude_runner.py`, git history, [provenance](PROVENANCE.md) |
| `agy` (Antigravity CLI) | used directly, read only | [ANTIGRAVITY.md](ANTIGRAVITY.md) |
| Slingshot | emulated locally | the prompt files below; never run in the product |
| Backlog.ai | emulated locally | the backlog outputs below; not produced by the product |
| Jira | not used | an import CSV only |

## Prompt files (exact)
In [`codegen/prompts/`](../codegen/prompts/): `00-seed-build.md`, `01-common-events.md`, `02-common-web-security.md`,
`03-ingestion-domain.md`, `04-ingestion-api.md`, `05-incident-domain.md`, `06-incident-messaging.md`,
`07-incident-web.md`, `08-diagnosis-chain.md`, `09-diagnosis-service.md`, `10-remediation-domain.md`,
`11-remediation-service.md`, `12-notification.md`, `13-gateway.md`, `14-m3-resilience.md`,
`15-m4-integration-tests.md`, `16-m4-bdd.md`, `17-m5-containers.md`, `18-m5-k8s-terraform-cicd.md`,
`19-m6-observability.md`, `20-docs-final.md`. System prompt: [`codegen/system-prompt.md`](../codegen/system-prompt.md).
Contract: [`codegen/contract.md`](../codegen/contract.md).
Later fix and review rounds used the task files in [`codegen/tasks/`](../codegen/tasks/).

## Backlog outputs
- [BACKLOG.md](../backlog/BACKLOG.md) (authoritative), [BOARD.md](../backlog/BOARD.md),
  [jira-import.csv](../backlog/jira-import.csv)
- [Backlog ids against commits](EXECUTION_LINKS.md), [estimates against actuals](ESTIMATES_VS_ACTUALS.md)

## Where planning-board evidence would go
[`docs/evidence/tools/`](evidence/tools/README.md). It holds no export, because none exists.
