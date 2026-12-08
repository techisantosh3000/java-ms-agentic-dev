#!/usr/bin/env python3
"""Write docs/TRACEABILITY.md: every backlog id -> feature file or test -> main source file.

  python scripts/gen_traceability.py          # write the document
  python scripts/gen_traceability.py --check  # exit 1 when the committed document is stale

The ids and feature files come from backlog/BACKLOG.md. The tests and sources of a story are listed in MAPPING below;
a name that no longer matches a file is dropped, and a story left without a test or a source is reported under "Gaps".
"""
from __future__ import annotations

import argparse
import functools
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = "docs/TRACEABILITY.md"

# story -> (tests, main sources); a name without "/" is a Java class, otherwise a path from the repository root
MAPPING: dict[str, tuple[list[str], list[str]]] = {
    "S1": (["WebhookControllerTest", "ParserRegistryTest", "FingerprinterTest"], ["WebhookController", "IngestionService"]),
    "S2": (["IngestionServiceTest", "RedisIdempotencyStoreTest"], ["RedisIdempotencyStore", "IngestionService"]),
    "S3": (["LogRedactorTest"], ["LogRedactor"]),
    "S4": (["IncidentDedupTest", "IncidentServiceTest"], ["IncidentService"]),
    "S5": (["IncidentControllerTest"], ["IncidentController"]),
    "S6": (["IncidentServiceTest", "IncidentControllerTest"], ["IncidentController", "IncidentService"]),
    "S7": (["DiagnosisChainTest", "RuleClassifierTest"], ["DiagnosisService", "RuleClassifier"]),
    "S8": (["LlmResponseParserTest", "OllamaLlmClientTest", "StubLlmClientTest"], ["OllamaLlmClient", "StubLlmClient"]),
    "S9": (["KnownFixServiceTest"], ["KnownFixService"]),
    "S10": (["RemediationPolicyTest", "RemediationServiceTest"], ["RemediationService"]),
    "S11": (["RemediationControllerTest", "RemediationServiceTest"], ["RemediationController", "RemediationService"]),
    "S12": (["NotificationDispatcherTest", "NotificationEventListenerTest"], ["NotificationDispatcher"]),
    "S13": (["GatewaySecurityTest", "SecurityConfigTest", "BffSecurityTest"],
            ["triage-common/src/main/java/com/publicissapient/triage/common/security/SecurityConfig.java",
             "api-gateway/src/main/java/com/publicissapient/triage/gateway/config/SecurityConfig.java"]),
    "S14": (["CorrelationIdGlobalFilterTest", "GatewaySecurityTest"],
            ["CorrelationIdGlobalFilter", "api-gateway/src/main/resources/application.yml"]),
    "S15": (["scripts/test_secret_hygiene.py"], ["scripts/secret_scan_evidence.py", "infra/local/env.template"]),
    "S16": (["KafkaErrorHandlingConfigTest", "DeadLetterIT"], ["KafkaErrorHandlingConfig"]),
    "S17": (["OllamaLlmClientTest", "AirflowOrchestratorClientTest"], ["OllamaLlmClient", "AirflowOrchestratorClient"]),
    "S18": (["RunCucumberTest", "scripts/check_m4.py"], ["pom.xml"]),
    "S19": (["scripts/smoke_test.py", "scripts/test_hardening.py"],
            [".github/workflows/ci.yml", "infra/terraform/main.tf", "scripts/deploy-local.ps1"]),
    "S20": (["IncidentMetricsTest", "DiagnosisServiceTest"],
            ["DiagnosisService", "infra/observability/prometheus", "infra/observability/grafana"]),
}


# Outcomes of docs/01-problem-statement.md. "enabler" marks work that no outcome measures directly.
OUTCOMES = {
    "O1": "Duplicate alerts per upstream outage", "O2": "Mean time to triage",
    "O3": "Unsafe retries executed without approval", "O4": "Transient failures resolved without a human",
    "O5": "Diagnosis accuracy",
}
STORY_OUTCOMES: dict[str, list[str]] = {
    "S1": ["O2"], "S2": ["O1"], "S3": [], "S4": ["O1"], "S5": ["O2"], "S6": ["O5"], "S7": ["O2", "O5"], "S8": ["O5"],
    "S9": ["O2", "O5"], "S10": ["O4", "O3"], "S11": ["O3"], "S12": ["O2"], "S13": ["O3"], "S14": [], "S15": [],
    "S16": [], "S17": [], "S18": [], "S19": [], "S20": ["O1", "O2"],
}


# Why a story has no Gherkin feature file. A story without an entry here is an unjustified gap.
NO_FEATURE: dict[str, str] = {
    "S1": "request parsing and fingerprinting are input/output tables, covered by parser and controller tests",
    "S2": "idempotency is a single store call, covered by unit tests of the service and the Redis store",
    "S3": "redaction is a table of patterns, covered by parameterised unit tests",
    "S5": "read-only query endpoint, covered by controller tests",
    "S12": "fan-out to channels, covered by dispatcher and listener tests",
    "S13": "access rules are status codes per role, covered by security tests",
    "S14": "gateway filter and route configuration, covered by gateway tests",
    "S15": "repository hygiene rule, covered by a script test",
    "S16": "broker retry and dead letter need a real broker, covered by a unit test and DeadLetterIT",
    "S17": "outbound client resilience, covered by client tests against a stub server",
    "S18": "build setup with no user behaviour, covered by the test run itself and scripts/check_m4.py",
    "S19": "delivery tooling with no user behaviour, covered by script tests and the smoke test",
    "S20": "metric emission, covered by unit tests of the meters",
}


def outcome_of(stories: list[str]) -> str:
    found = sorted({o for s in stories for o in STORY_OUTCOMES.get(s, [])})
    return ", ".join(found) if found else "enabler"


@functools.lru_cache(maxsize=4)
def java_files(root: Path) -> dict[str, list[str]]:
    """Class name -> paths, over the src folder of every module."""
    index: dict[str, list[str]] = {}
    for path in sorted(root.glob("*/src/**/*.java")):
        index.setdefault(path.stem, []).append(path.relative_to(root).as_posix())
    return index


def resolve(root: Path, names: list[str]) -> list[str]:
    found = []
    for name in names:
        if "/" in name or name == "pom.xml":
            if (root / name).exists():
                found.append(name)
        else:
            found += java_files(root).get(name, [])
    return found


def parse(text: str) -> list[dict]:
    """Backlog items in document order: epics (E1), features (F1.1) and stories (S1) with their feature file."""
    items, epic, feature = [], None, None
    for line in text.splitlines():
        head = re.match(r"(#{2,4}) ((?:E|S)\d+|F\d+\.\d+) (.*)", line)
        if head:
            ident, title = head.group(2), re.sub(r"\s*(\[\d+ pts\]| - \d+ .*$|\(M[\d-]+\).*$)", "", head.group(3)).strip()
            item = {"id": ident, "title": title, "stories": [], "feature_file": None}
            items.append(item)
            if ident.startswith("E"):
                epic, feature = item, None
            elif ident.startswith("F"):
                feature = item
            else:
                for parent in (epic, feature):
                    if parent:
                        parent["stories"].append(ident)
            continue
        link = re.match(r"Feature file: \[[^\]]+\]\(\.\./([^)]+)\)", line)
        if link and items:
            items[-1]["feature_file"] = link.group(1)
    return items


def links(paths: list[str]) -> str:
    return "<br>".join(f"[{p.rsplit('/', 1)[-1]}](../{p})" for p in paths) if paths else "none"


def render(root: Path) -> str:
    text = (root / "backlog/BACKLOG.md").read_text(encoding="utf-8")
    items = parse(text)
    gaps, rows, parents = [], [], []
    for item in items:
        ident = item["id"]
        if not ident.startswith("S"):
            parents.append(f"| {ident} | {item['title']} | {', '.join(item['stories']) or 'none'} |")
            if not item["stories"]:
                gaps.append(f"- {ident}: no story under it in the backlog.")
            continue
        tests, sources = (resolve(root, names) for names in MAPPING.get(ident, ([], [])))
        feature = [item["feature_file"]] if item["feature_file"] and (root / item["feature_file"]).is_file() else []
        rows.append(f"| {ident} | {outcome_of([ident])} | {item['title']} | {links(feature)} | {links(tests)} | {links(sources)} |")
        if not (feature or tests):
            gaps.append(f"- {ident}: no feature file or test is mapped (add it to `scripts/gen_traceability.py`).")
        if not sources:
            gaps.append(f"- {ident}: no main source file is mapped (add it to `scripts/gen_traceability.py`).")
        if not feature:
            reason = NO_FEATURE.get(ident)
            gaps.append(f"- {ident}: no Gherkin feature file carries this story. "
                        + (f"Justified: {reason}." if reason else "NOT JUSTIFIED."))
    known = {item["id"] for item in items}
    for ident in sorted(set(re.findall(r"\b[A-Z]{1,5}-\d+\b", text)) - known):
        gaps.append(f"- {ident}: appears in the backlog text but is not a backlog item.")
    chain = []
    for outcome, title in OUTCOMES.items():
        for epic in (i for i in items if re.fullmatch(r"E\d+", i["id"])):
            stories = [s for s in epic["stories"] if outcome in STORY_OUTCOMES.get(s, [])]
            if stories:
                chain.append(f"| {outcome} {title} | {epic['id']} {epic['title']} | {', '.join(stories)} |")
    return "\n".join([
        "# Traceability: backlog to tests to code", "",
        "Generated by `scripts/gen_traceability.py` from `backlog/BACKLOG.md`; do not edit by hand. A link shows where "
        "a story is implemented and tested. It does not show that a test run passed: see [testing](TESTING.md).", "",
        "## Problem statement to story", "",
        "The [problem statement](01-problem-statement.md) (duplicate alerts, slow triage, fixes held in people's heads, "
        "unsafe retries) is measured by outcomes O1 to O5; each outcome is served by epics and their stories. The "
        "mapping is kept in `scripts/gen_traceability.py`.", "",
        "| Outcome | Epic | Stories |", "|---|---|---|", *chain, "",
        "## Stories", "", "| Id | Outcome | Story | Feature file | Test | Main source |", "|---|---|---|---|---|---|", *rows, "",
        "## Epics and features", "", "| Id | Title | Stories |", "|---|---|---|", *parents, "",
        "## Gaps", "", *(gaps or ["None."]), ""])


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args(argv)
    root = Path(args.root)
    document, target = render(root), root / OUT
    if args.check:
        current = target.read_text(encoding="utf-8") if target.is_file() else ""
        print("TRACEABILITY " + ("PASS" if current == document else "FAIL (stale: run scripts/gen_traceability.py)"))
        return 0 if current == document else 1
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(document, encoding="utf-8", newline="\n")
    print(f"wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
