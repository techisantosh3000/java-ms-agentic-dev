#!/usr/bin/env python3
"""Single source of truth for the Jira backlog.
Emits backlog/jira-import.csv (Jira CSV importer: map 'Issue Id' and 'Parent') and backlog/BACKLOG.md.
Run: python3 backlog/generate_backlog.py  (validation: --check)"""
import csv, re, sys, pathlib

# (key, epic summary, milestone, [ (story_key, summary, points, gherkin_AC, [tasks]) ])
EPICS = [
 ("E1", "Failure Ingestion", "M2", [
  ("S1", "As an orchestrator I can POST a failure webhook and get 202 with an eventId", 5,
   "Given a valid Airflow payload and an INGESTOR token\nWhen POST /api/v1/webhooks/airflow\nThen 202 with eventId and a 64-hex fingerprint\nAnd pipeline.failure.received.v1 is published",
   ["Implement FailurePayloadParser strategies (airflow, adf, databricks, generic)", "Implement Fingerprinter with error normalisation", "Implement WebhookController + DTO validation", "Kafka producer for pipeline.failure.received.v1"]),
  ("S2", "As the platform I drop duplicate webhooks for the same run/task", 3,
   "Given the same runId+taskId is posted twice within 24h\nThen the second call returns 202 with duplicate=true\nAnd no second event is published",
   ["Redis SET NX idempotency key with 24h TTL", "Fail-open when Redis is unavailable"]),
  ("S3", "As security I want secrets and PII redacted from error messages", 3,
   "Given an error containing an email, a bearer token and a JDBC password\nWhen normalised\nThen all three are replaced by [REDACTED]",
   ["Implement LogRedactor with unit tests", "Truncate errorMessage to 8KB"]),
 ]),
 ("E2", "Incident Management", "M2", [
  ("S4", "As an engineer repeated failures with the same fingerprint roll up into one incident", 5,
   "Given an OPEN incident with fingerprint F\nWhen another failure with fingerprint F arrives\nThen occurrenceCount increases by 1\nAnd no incident.opened.v1 is published",
   ["Incident aggregate + IncidentStatus state machine", "Partial unique index on fingerprint (Flyway V1)", "Idempotent consumer (processed_event)"]),
  ("S5", "As a viewer I can list and view incidents with filters and paging", 3,
   "Given 25 incidents\nWhen GET /api/v1/incidents?status=OPEN&size=20\nThen 20 items are returned and totalElements matches",
   ["IncidentController + query service", "Indexes (status, opened_at), (pipeline_id, opened_at)"]),
  ("S6", "As an engineer I can resolve an incident and optionally save a known fix", 3,
   "Given a DIAGNOSED incident\nWhen POST /resolve with saveAsKnownFix=true\nThen status=RESOLVED and incident.resolved.v1 is published with saveAsKnownFix=true\nAnd resolving a RESOLVED incident returns 409",
   ["Resolve/dismiss commands", "@ControllerAdvice mapping IllegalStateTransition to 409"]),
 ]),
 ("E3", "AI Diagnosis", "M2", [
  ("S7", "As an engineer every incident gets a root-cause category, confidence and suggested fix", 8,
   "Given incident.opened.v1 with 'cannot resolve discount_pct given input columns'\nThen incident.diagnosed.v1 has category=SCHEMA_DRIFT, source=RULE, confidence>=0.9",
   ["Chain: KnownFix -> Rule -> LLM -> Fallback handlers", "Rule classifier regex table", "Diagnosis persistence + unique(incident_id)"]),
  ("S8", "As the platform I use an LLM for errors that rules cannot classify", 8,
   "Given an error matching no rule and the stub LLM returns DATA_QUALITY 0.7\nThen source=LLM and category=DATA_QUALITY\nAnd invalid LLM JSON falls back to UNKNOWN with confidence 0",
   ["LlmClient port + Spring AI adapter + deterministic stub adapter", "PromptFactory with delimited log block", "Output schema validation"]),
  ("S9", "As the platform I reuse confirmed fixes for recurring fingerprints without calling the LLM", 5,
   "Given incident.resolved.v1 with saveAsKnownFix=true for fingerprint F\nWhen a new incident with F opens\nThen source=KNOWN_FIX and the LLM is not called",
   ["KnownFix aggregate + Redis cache-aside", "Known-fix REST endpoints"]),
 ]),
 ("E4", "Remediation", "M2", [
  ("S10", "As the platform I auto-retry low-risk failures above the confidence threshold", 5,
   "Given category=TRANSIENT_INFRA, confidence=0.85 and attempt 1\nThen an AUTO_RETRY action is executed via OrchestratorClient\nAnd remediation.executed.v1 has status=SUCCEEDED",
   ["RemediationPolicy evaluation", "RemediationActionFactory", "OrchestratorClient port + simulated adapter"]),
  ("S11", "As an engineer I approve or reject proposed remediations", 5,
   "Given category=SCHEMA_DRIFT\nThen the action is PENDING_APPROVAL and remediation.proposed.v1 is published\nWhen an ENGINEER approves\nThen status moves to EXECUTING then SUCCEEDED/FAILED\nAnd a VIEWER approving gets 403",
   ["Approve/reject endpoints with @PreAuthorize", "Optimistic locking on action"]),
 ]),
 ("E5", "Notification", "M3", [
  ("S12", "As on-call I receive an alert for new, diagnosed and resolved incidents", 3,
   "Given incident.diagnosed.v1\nThen every enabled channel gets one message with category, confidence and suggested fix\nAnd delivery is recorded",
   ["Observer: Notifier implementations (log, slack)", "Delivery log + retry"]),
 ]),
 ("E6", "Security & API Gateway", "M2", [
  ("S13", "As security all APIs require a valid JWT and enforce RBAC", 5,
   "Given no token\nThen 401\nGiven a VIEWER token on POST /resolve\nThen 403\nGiven an ENGINEER token\nThen 200",
   ["Keycloak realm export (roles, clients, test users)", "Resource server config in every service", "Role hierarchy ADMIN>ENGINEER>VIEWER"]),
  ("S14", "As the platform all traffic enters through the gateway with routing, rate limiting and correlation IDs", 3,
   "Given a request without X-Correlation-Id\nThen the gateway adds one and it appears in downstream logs\nAnd more than 50 req/s per client returns 429",
   ["Spring Cloud Gateway routes", "CorrelationIdFilter", "Redis rate limiter"]),
  ("S15", "As security no secrets are hard-coded", 2,
   "Given the repository\nWhen gitleaks runs in CI\nThen zero findings",
   [".env.example + env placeholders", "gitleaks CI step"]),
 ]),
 ("E7", "Resilience & Messaging", "M3", [
  ("S16", "As the platform failed messages are retried with backoff and then sent to a DLQ", 5,
   "Given a consumer throws 3 times\nThen the message lands on <topic>.dlq with the exception headers\nAnd the partition continues processing",
   ["DefaultErrorHandler + ExponentialBackOff", "DeadLetterPublishingRecoverer", "Topic config (partitions, retention)"]),
  ("S17", "As the platform LLM and orchestrator outages do not cascade", 3,
   "Given the LLM fails 5 of 10 calls\nThen the circuit opens and diagnoses return FALLBACK/UNKNOWN without waiting for timeouts",
   ["Resilience4j circuit breaker + timeouts", "Structured JSON logging with correlationId"]),
 ]),
 ("E8", "Quality, Delivery & Observability", "M4-M6", [
  ("S18", "As QA every story has BDD scenarios, mocked integration tests and 60%+ unit coverage", 8,
   "Given mvn verify\nThen JaCoCo line coverage >= 60% per service\nAnd Cucumber scenarios tagged with story keys pass",
   ["Test data builders + scenario catalogue", "WireMock/Testcontainers integration tests", "Cucumber features per epic"]),
  ("S19", "As DevOps the platform deploys to Kubernetes from CI/CD with Terraform-provisioned infra", 8,
   "Given a merge to main\nThen CI builds, tests, scans, pushes images\nAnd CD deploys and the smoke test passes",
   ["Multi-stage Dockerfiles + compose", "Terraform modules", "K8s manifests", "CI/CD pipelines"]),
  ("S20", "As a platform lead I see MTTD, category mix, LLM latency and traces", 5,
   "Given the demo flow\nThen the Grafana dashboard shows the incident and Jaeger shows one trace webhook->notification",
   ["Micrometer custom metrics", "Grafana dashboard JSON", "OpenTelemetry -> Jaeger"]),
 ]),
]

# epic -> [(feature id, feature name, [story keys])]
FEATURES = {
 "E1": [("F1.1", "Webhook intake", ["S1", "S2"]), ("F1.2", "Redaction", ["S3"])],
 "E2": [("F2.1", "Incident lifecycle", ["S4", "S6"]), ("F2.2", "Incident queries", ["S5"])],
 "E3": [("F3.1", "Diagnosis chain", ["S7", "S8"]), ("F3.2", "Known fixes", ["S9"])],
 "E4": [("F4.1", "Automatic remediation", ["S10"]), ("F4.2", "Approval workflow", ["S11"])],
 "E5": [("F5.1", "Alert delivery", ["S12"])],
 "E6": [("F6.1", "Authentication and authorisation", ["S13"]), ("F6.2", "Edge gateway", ["S14"]), ("F6.3", "Secret hygiene", ["S15"])],
 "E7": [("F7.1", "Message resilience", ["S16"]), ("F7.2", "Dependency resilience", ["S17"])],
 "E8": [("F8.1", "Quality", ["S18"]), ("F8.2", "Delivery", ["S19"]), ("F8.3", "Observability", ["S20"])],
}

ROOT = pathlib.Path(__file__).parent

def feature_files():
    """story key -> .feature files whose scenarios carry its tag, as links relative to backlog/."""
    found = {}
    for path in sorted(ROOT.parent.glob("*/src/test/resources/features/*.feature")):
        for key in sorted(set(re.findall(r"@(S\d+)\b", path.read_text(encoding="utf-8")))):
            found.setdefault(key, []).append(f"[{path.name}](../{path.relative_to(ROOT.parent).as_posix()})")
    return found

def markdown():
    links = feature_files()
    points = {s[0]: s[2] for e in EPICS for s in e[3]}
    features = sum(len(v) for v in FEATURES.values())
    md = ["# Backlog (generated, do not edit; edit generate_backlog.py)", "",
          "This repository backlog is the authoritative source. No Jira or Backlog.ai board export exists: Jira was "
          "unreachable, and [jira-import.csv](jira-import.csv) was never imported. Board view: [BOARD.md](BOARD.md).", "",
          f"Hierarchy: Epic > Feature > Story. {len(EPICS)} epics, {features} features, {len(points)} stories, "
          f"{sum(points.values())} story points.", ""]
    for ek, esum, ms, stories in EPICS:
        by_key = {s[0]: s for s in stories}
        md += [f"## {ek} {esum} ({ms}) - {len(FEATURES[ek])} features, {len(stories)} stories, "
               f"{sum(points[k] for k in by_key)} pts", ""]
        for fid, name, keys in FEATURES[ek]:
            md += [f"### {fid} {name} - {len(keys)} stories, {sum(points[k] for k in keys)} pts", ""]
            for key in keys:
                sk, ssum, pts, ac, tasks = by_key[key]
                md.append(f"#### {sk} {ssum} [{pts} pts]")
                md.append("Feature file: " + (", ".join(links[sk]) if sk in links else "none (no scenario carries this tag)"))
                md += ["```gherkin", ac, "```"] + [f"- [ ] {t}" for t in tasks] + [""]
    return "\n".join(md)

def rows():
    for ek, esum, ms, stories in EPICS:
        yield dict(id=ek, type="Epic", parent="", summary=esum, desc=f"Milestone {ms}", pts="", labels=f"triage {ms}")
        for sk, ssum, pts, ac, tasks in stories:
            yield dict(id=sk, type="Story", parent=ek, summary=ssum, desc="Acceptance criteria:\n" + ac, pts=str(pts), labels=f"triage {ms} {sk}")
            for i, t in enumerate(tasks, 1):
                yield dict(id=f"{sk}-T{i}", type="Sub-task", parent=sk, summary=t, desc="", pts="", labels=f"triage {ms} {sk}")

def check(rs):
    for ek, _, _, stories in EPICS:
        grouped = sorted(k for _, _, keys in FEATURES[ek] for k in keys)
        assert grouped == sorted(s[0] for s in stories), f"{ek}: every story belongs to exactly one feature"
    ids = [r["id"] for r in rs]
    assert len(ids) == len(set(ids)), "duplicate ids"
    idset = set(ids)
    for r in rs:
        assert not r["parent"] or r["parent"] in idset, f"bad parent {r['parent']}"
        if r["type"] == "Story":
            d = r["desc"]
            assert "Given" in d and "Then" in d, f"{r['id']} missing Gherkin"
            assert int(r["pts"]) in (1, 2, 3, 5, 8, 13), f"{r['id']} non-Fibonacci points"
    return len([r for r in rs if r["type"] == "Epic"]), len([r for r in rs if r["type"] == "Story"]), len([r for r in rs if r["type"] == "Sub-task"])

def main():
    rs = list(rows())
    e, s, t = check(rs)
    if "--check" in sys.argv:
        print(f"backlog OK: {e} epics, {s} stories, {t} sub-tasks"); return
    with open(ROOT / "jira-import.csv", "w", newline="") as f:
        w = csv.writer(f, quoting=csv.QUOTE_ALL)
        w.writerow(["Issue Id", "Issue Type", "Parent", "Summary", "Description", "Story Points", "Labels"])
        for r in rs:
            w.writerow([r["id"], r["type"], r["parent"], r["summary"], r["desc"], r["pts"], r["labels"]])
    (ROOT / "BACKLOG.md").write_text(markdown(), encoding="utf-8", newline="\n")
    print(f"wrote jira-import.csv + BACKLOG.md: {e} epics, {s} stories, {t} sub-tasks")

if __name__ == "__main__":
    main()
