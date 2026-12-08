#!/usr/bin/env python3
"""Static completeness gate for codegen/tasks/verdict-10-assessment5.md, including every verdict-9 check.
No containers. Exit 0 only when every check passes. `--final` also requires the evidence of the user's live run.

These are presence and consistency checks: they show that an artefact exists and that what it cites exists.
They do not show that anything ran; docs/evidence/live-run.md and the logs do that."""
import argparse
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_verdict9 as v9  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
BACKEND = ("ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service")
ALLOWED_CALLERS = {"api-gateway", "bff", "prometheus"}
UNPUBLISHED = BACKEND + ("postgres", "kafka", "redis")


rd, has = v9.rd, v9.has


def paths_in(text):
    """Repository paths written between backticks."""
    return re.findall(r"`((?:[\w.\-]+/)+[\w.\-]+\.\w+)`", text)


def missing(root, text):
    return sorted({p for p in paths_in(text) if not (root / p).is_file()})


def test_classes(root):
    return {p.stem for p in root.glob("*/src/test/**/*.java")}


def table_rows(section):
    rows = [[c.strip() for c in line.strip().strip("|").split("|")]
            for line in section.splitlines() if line.strip().startswith("|")]
    return [r for r in rows[1:] if not set("".join(r)) <= set("-: ")]


def section_of(text, heading):
    m = re.search(rf"(?ims)^##+\s*{re.escape(heading)}.*?$(.*?)(?=^## |\Z)", text)
    return m.group(1) if m else ""


def network_policy_ok(root):
    """A default deny exists, and every policy that admits traffic to a service names only the allowed callers."""
    docs = []
    for f in sorted((root / "k8s").rglob("*.yaml")) if (root / "k8s").is_dir() else []:
        docs += [d for d in re.split(r"(?m)^---\s*$", f.read_text(encoding="utf-8", errors="ignore")) if "kind: NetworkPolicy" in d]
    deny = any(re.search(r"(?m)^  podSelector: \{\}\s*$", d) and "ingress:" not in d and "egress:" not in d for d in docs)
    for d in docs:
        head, sep, rules = d.partition("\n  ingress:")
        if sep and any(s in head for s in BACKEND):
            callers = set()
            for single in re.findall(r"app\.kubernetes\.io/name:\s*([\w\-]+)", rules):
                callers.add(single)
            for group in re.findall(r"values:\s*\[([^\]]*)\]", rules):
                callers |= {x.strip() for x in group.split(",")}
            if not callers or not callers <= ALLOWED_CALLERS or "podSelector: {}" in rules or "ipBlock" in rules:
                return False
    return deny


def compose_ok(root):
    text = rd(root, "docker-compose.yml")
    if not re.search(r"(?m)^    internal: true\s*$", text):
        return False
    blocks = dict(re.findall(r"(?ms)^  ([a-z0-9\-]+):\n(.*?)(?=^  [a-z0-9\-]+:\n|^\S|\Z)", text))
    return all(s in blocks and "ports:" not in blocks[s] for s in UNPUBLISHED)


def check(root: Path, final: bool) -> list[tuple[str, bool, str]]:
    r = list(v9.check(root, final))

    def add(name, ok, hint=""):
        r.append((name, bool(ok), hint))

    tests = test_classes(root)

    # A: secrets, measured by an independent scanner
    try:
        import third_party_scan
        found = third_party_scan.third_party_hits(root)
        add("S1 independent scanner (detect-secrets) finds nothing", not found, f"{len(found)}: run scripts/third_party_scan.py")
    except ImportError:
        add("S1 independent scanner (detect-secrets) finds nothing", False, "pip install detect-secrets==1.5.0")
    add("S2 repository secret regression test", "sse.scan(ROOT)" in rd(root, "codegen/tests/test_secret_scan_regression.py"))

    # B: use case
    readme = rd(root, "README.md")
    e2e = section_of(readme, "End-to-end example")
    topics = re.findall(r'"([a-z.]+\.v\d)"', rd(root, "triage-common/src/main/java/com/publicissapient/triage/common/event/Topics.java"))
    add("U1 README has an end-to-end example", "/api/v1/webhooks/" in e2e and "notification" in e2e
        and any(t in e2e for t in topics), "real endpoint, topic from Topics.java, notification")
    rows = table_rows(section_of(readme, "Outcomes"))
    bad = [row[0] for row in rows if not (len(row) >= 5 and row[1] and ".feature" in row[2] and "Test" in row[3] and ".java" in row[4])]
    cited = missing(root, section_of(readme, "Outcomes"))
    add("U2 README outcomes: journey, feature file, test class and code per outcome", rows and not bad and not cited,
        "incomplete: " + ", ".join(bad) + " missing files: " + ", ".join(cited))
    replay = rd(root, "docs/evidence/outcomes-replay.md")
    add("U3 replayed workload test and its report", "OutcomeReplayTest" in tests and all(k in replay for k in ("REPLAYED", "SYNTHETIC", "Formula")))
    docs_text = readme + "".join(p.read_text(encoding="utf-8", errors="ignore") for p in (root / "docs").rglob("*.md")) if (root / "docs").is_dir() else readme
    add("U4 no 'assumed baseline' wording left", bool(docs_text) and not re.search(r"(?i)assumed baseline|baseline \(assumed\)", docs_text))

    # C: architecture and domain
    cm = rd(root, "docs/CONTEXT_MAP.md")
    add("A1 docs/CONTEXT_MAP.md names relationships",
        has(root, "docs/CONTEXT_MAP.md", "anti-corruption", "open host", "conformist", "shared kernel"))
    add("A2 files cited by CONTEXT_MAP.md exist", cm and not missing(root, cm), ", ".join(missing(root, cm)))
    add("A3 docs/BOUNDARIES.md trade-offs", has(root, "docs/BOUNDARIES.md", "coupling", "cohesion", "triage-common", "kafka", "postgresql", "keycloak"))
    add("A4 TRACEABILITY.md has an Outcome column", re.search(r"(?m)^\|.*\bOutcome\b.*\|", rd(root, "docs/TRACEABILITY.md")))

    # D: planning
    add("P1 PLAN.md has a risk register", has(root, "docs/PLAN.md", "risk register", "mitigation", "status"))
    eva = rd(root, "docs/ESTIMATES_VS_ACTUALS.md").lower()
    add("P2 docs/ESTIMATES_VS_ACTUALS.md (dated)", "estimate" in eva and "actual" in eva and re.search(r"\d{4}-\d{2}-\d{2}", eva))

    # E: BFF
    bff = "\n".join(p.read_text(encoding="utf-8", errors="ignore") for p in root.glob("bff/src/test/**/*.java"))
    add("F1 BFF test: ended session answers 401", "SessionEndTest" in tests and "isUnauthorized" in bff)
    front = "\n".join(p.read_text(encoding="utf-8", errors="ignore") for p in root.glob("frontend/src/**/*.test.tsx"))
    add("F2 frontend test: 401 leads to sign-in", "401" in front and re.search(r"(?i)sign.?in|login", front))
    add("F3 BFF_SESSION.md reviewer steps", has(root, "docs/BFF_SESSION.md", "reviewer steps", "HttpOnly", "logout", "expir", "SessionEndTest"))

    # F: security
    add("X1 NetworkPolicy: default deny plus allow only gateway/bff", network_policy_ok(root))
    add("X2 docs/AUDIT.md retention and access control", has(root, "docs/AUDIT.md", "retention", "access"))
    add("X3 docs/INTERNAL_ACCESS.md", has(root, "docs/INTERNAL_ACCESS.md", "NetworkPolicy", "compose", "test"))
    add("X4 compose: services and data stores unpublished, on an internal network", compose_ok(root))
    add("X5 SECRETS.md: retrieval is runtime-only", has(root, "docs/SECRETS.md", "runtime-only", "External Secrets"))

    # G: messaging and testing
    semantics = sorted((root / "docs").glob("*SEMANTICS*.md")) + sorted((root / "docs").glob("*semantics*.md"))
    text = semantics[0].read_text(encoding="utf-8", errors="ignore") if semantics else ""
    claims = table_rows(section_of(text, "Claims and the tests"))
    unnamed = [c[0] for c in claims if not any(t in " ".join(c[1:]) for t in tests)]
    add("M1 delivery semantics: every claim names an existing test",
        claims and not unnamed and all(k in text for k in ("Test", "retry", "ordering")), ", ".join(unnamed))
    add("M2 test-scenarios.md risk basis", has(root, "docs/test-scenarios.md", "risk", "likelihood", "impact"))
    ci = rd(root, ".github/workflows/ci.yml")
    add("M3 CI uploads test and coverage reports; CI_CD.md says no local runs",
        all(k in ci for k in ("upload-artifact", "surefire-reports", "jacoco")) and has(root, "docs/CI_CD.md", "not available locally"))

    # H: delivery and live evidence
    add("E1 evidence.ps1 writes RESULT: PASS|FAIL", "RESULT: PASS" in rd(root, "scripts/evidence.ps1"))
    add("D1 docs/DEPLOY.md names the primary route", has(root, "docs/DEPLOY.md", "primary", "smoke_test.py", "recover", "teardown", "other routes"))
    stale = [p.relative_to(root).as_posix() for p in [*root.glob("*.md"), *root.glob("docs/**/*.md")]
             if re.search(r"(?i)(ha(s|ve) not (yet )?been exercised|have not been started)", p.read_text(encoding="utf-8", errors="ignore"))]
    add("D2 no hand-written 'not exercised' sentences (see live-run.md)", docs_text and not stale, ", ".join(stale))
    add("D3 packager lists docs/evidence/live-run.md", "docs/evidence/live-run.md" in rd(root, "scripts/package_submission.py"))

    # I, J
    cn = section_of(rd(root, "docs/CLOUD_NATIVE.md"), "Real managed service: how to run it")
    add("I2 real managed service steps, labelled DESIGNED-ONLY", all(k in cn for k in ("DESIGNED-ONLY", "terraform", "endpoint_url", "CLOUD SMOKE")))
    prov, tool = rd(root, "docs/PROVENANCE.md").lower(), rd(root, "docs/TOOLCHAIN.md").lower()
    add("J1 PROVENANCE.md and TOOLCHAIN.md cover the same unavailable tools",
        all(k in prov and k in tool for k in ("slingshot", "backlog.ai", "jira")))

    if final:
        live = rd(root, "docs/evidence/live-run.md")
        for n, m in (("L1", "M6"), ("L2", "M5"), ("L3", "M4")):
            add(f"{n} live-run.md says {m} PASS", f"| {m} | PASS |" in live, "run scripts/evidence.ps1, then scripts/stamp_live_run.py")
    return r


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    ap.add_argument("--final", action="store_true")
    a = ap.parse_args(argv)
    res = check(Path(a.root).resolve(), a.final)
    for name, ok, hint in res:
        print(("PASS  " if ok else "FAIL  ") + name + ("" if ok or not hint else f"   ({hint})"))
    bad = [n for n, ok, _ in res if not ok]
    print(f"\nVERDICT-10 {'PASS' if not bad else 'FAIL'}: {len(res) - len(bad)}/{len(res)} checks")
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
