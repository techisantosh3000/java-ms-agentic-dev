# Release and sprint plan (as built)

Reconstructed from the backlog and git history; it is not a record of a team's sprint ceremonies.

## Assumptions
One developer working with AI coding agents; about 90 story points in total; one milestone per short iteration; no
cloud account; one 8 GB virtual machine.

## Sequencing
| Milestone | Content | Stories | Why here |
|---|---|---|---|
| M1 Design | problem, domain, C4, APIs, events, backlog | - | contracts first, so services can be generated against fixed names |
| M2 Core | ingestion, incidents, diagnosis, remediation, gateway, security | S1-S11, S13-S15 | the business flow and its security are the base for everything else |
| M3 Resilience | retries, DLQ, circuit breakers, notification | S12, S16, S17 | needs the event flow of M2 |
| M4 Testing | Testcontainers, BDD, coverage gate | S18 | tests the complete flow |
| M5 Delivery | containers, compose, k3s, Terraform, CI/CD | S19 | needs stable services |
| M6 Operations | metrics, traces, dashboards, alerts, documents | S20 | observes the deployed system |
| Review rounds | secrets, BFF session, tenancy, gates, architecture evidence | S13, S15, S18, S19 | review findings ([fixes](VERDICT-FIXES.md)) |

Story status: [backlog board](../backlog/BOARD.md).

## How estimates shaped sequencing and what changed during execution
The repository backlog ([BACKLOG.md](../backlog/BACKLOG.md)) is the authoritative source. No Jira or Backlog.ai board
export exists (Jira was unreachable).

<!-- gen:estimates -->
| milestone label | epics | stories | points |
|---|---|---|---|
| M2 | E1, E2, E3, E4, E6 | 14 | 63 |
| M3 | E5, E7 | 3 | 11 |
| M4-M6 | E8 | 3 | 21 |
<!-- /gen:estimates -->

- M2 carries most points, so it was cut into small generation steps (`codegen/prompts`), shared contracts first
  (`codegen/contract.md`). The 8-point stories (S7, S8) were split between the diagnosis rule/chain step and the
  persistence step.
- Notification (S12) and resilience (S16, S17) were placed after the event flow because they depend on it.
- S18 to S20 carry the label M4-M6 and ran last: they need a complete, deployable system.

| Date (`git log --date=short`) | Milestone | What happened | Record |
|---|---|---|---|
| 2026-11-26 | M2 | steps 00-13: shared module, five services, gateway | git history, `docs/checkpoints/M2.md` |
| 2026-11-26 | M3 | step 14: topics, retry, dead letter, circuit breakers | `docs/checkpoints/M3.md` |
| 2026-11-27 | M4 | steps 15-16: integration and BDD tests | `docs/checkpoints/M4.md` |
| 2026-11-27 | M5, M6 | steps 17-20: containers, k3s, Terraform, observability, final documents | `logs/m5-deploy-20261127-1453.log` |
| 2026-11-29 | change | existing deployment healed with the recorded lessons; M6 evidence passed | commit `1201fca`, `docs/LESSONS.md` |
| 2026-11-30 | change (not yet committed) | review (Verdict) rounds 1 and 2: secrets, BFF, tenancy, AWS design | `docs/VERDICT-FIXES.md`, `docs/STATUS.md` |
| 2026-12-01 | change (not yet committed) | round 3, M4 evidence rework (repeated verify runs, `BffSecurityTest`), round 4 | `docs/STATUS.md`, `logs/m4-verify-20261201-1806.log` |

Feature files: [diagnosis chain](../diagnosis-service/src/test/resources/features/diagnosis_chain.feature),
[incident de-duplication](../incident-service/src/test/resources/features/incident_dedup.feature),
[auto remediation](../remediation-service/src/test/resources/features/auto_remediation.feature).

## Risk register
Likelihood and impact are judgements (High / Medium / Low). Status is `open` until the linked evidence shows the
mitigation working. Dates are the date of the entry.

| Id | Risk | Likelihood | Impact | Mitigation | Status | Evidence | Date |
|---|---|---|---|---|---|---|---|
| R1 | A secret-like literal reaches the repository or the submission | Medium | High | two scanners, masked packaging, regression test | mitigated | [secret scan](evidence/secret-scan.md), [regression test](../codegen/tests/test_secret_scan_regression.py) | 2026-12-01 |
| R2 | The hardened containers and new networks fail at run time: they changed after the last recorded run | Medium | High | one live run (M4, M5, M6) with a recorded result | open | [live run status](evidence/live-run.md) | 2026-12-01 |
| R3 | An event is lost because publishing is not atomic with the database change (no outbox) | Low | High | documented; replay from the sender; outbox not built | open | [known gaps](DELIVERY_SEMANTICS.md#known-gaps) | 2026-12-01 |
| R4 | The 8 GB machine or the 15 GB disk cannot hold the stacks | High | Medium | one stack at a time, memory limits, no local LLM | open | [lessons](LESSONS.md) | 2026-12-01 |
| R5 | CI has never run, so pipeline-only gates (CodeQL, dependency check, ZAP) are unproven | High | Medium | local equivalents where they exist; artifacts kept by the workflow | open | [pipeline](CI_CD.md#local-equivalents-and-evidence) | 2026-12-01 |
| R6 | The real managed service behaves differently from the emulator | Medium | Medium | steps written for a real run; label stays DESIGNED-ONLY | open | [how to run it](CLOUD_NATIVE.md#real-managed-service-how-to-run-it) | 2026-12-01 |
| R7 | Outcome targets are accepted although only a synthetic workload was measured | Medium | Medium | limits stated with each figure; accuracy not claimed | open | [replayed workload](evidence/outcomes-replay.md) | 2026-12-01 |
| R8 | The audit trail is lost or altered: no separate store or retention locally | Medium | Medium | documented; log shipping needed before relying on it | open | [audit](AUDIT.md) | 2026-12-01 |

Estimates against actuals, with dates: [ESTIMATES_VS_ACTUALS.md](ESTIMATES_VS_ACTUALS.md).

## Capability to backlog to code to test
Paths are module directories; test names are classes below `src/test`.

| Capability | Backlog | Code | Test |
|---|---|---|---|
| Webhook ingestion | S1 | `ingestion-service/src/main` | `WebhookControllerTest`, `PublicEdgeTest` |
| Duplicate suppression | S2 | `ingestion-service/src/main` | `IngestionServiceTest` |
| Redaction | S3 | `ingestion-service/src/main` | `LogRedactorTest` |
| Incident de-duplication | S4 | `incident-service/src/main` | `IncidentDedupTest`, `IncidentServiceTest` |
| Incident API | S5, S6 | `incident-service/src/main` | `IncidentControllerTest` |
| Diagnosis chain, LLM, known fixes | S7-S9 | `diagnosis-service/src/main` | `diagnosis-service/src/test` |
| Auto-retry and approval | S10, S11 | `remediation-service/src/main` | `RemediationPolicyEdgeTest`, `RemediationControllerTest` |
| Notification | S12 | `notification-service/src/main` | `notification-service/src/test` |
| JWT and RBAC | S13 | `triage-common/src/main`, `bff/src/main` | `SecurityConfigTest`, `BffApiTest` |
| Gateway | S14 | `api-gateway/src/main` | `GatewaySecurityTest` |
| No hard-coded secrets | S15 | `infra`, `scripts` | `scripts/test_bff_wiring.py`, CI gitleaks |
| Retry and DLQ | S16 | `triage-common/src/main` | `triage-common/src/test` |
| Circuit breakers | S17 | `diagnosis-service/src/main`, `remediation-service/src/main` | `AirflowOrchestratorClientTest` |
| Quality gates | S18 | `pom.xml`, `.github/workflows/ci.yml` | JaCoCo check, `StructuredLogTest` |
| Deployment | S19 | `k8s`, `infra/terraform`, `scripts` | `scripts/smoke_test.py` |
| Observability | S20 | `infra/observability` | `scripts/check_targets.py`, `scripts/check_traces.py` |

## Risks and execution links
- [Risk register](RISKS.md)
- [Backlog ids against commits](EXECUTION_LINKS.md)
- [Planning tool exports](evidence/tools/README.md)
