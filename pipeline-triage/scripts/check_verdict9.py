#!/usr/bin/env python3
"""Static completeness gate for codegen/tasks/verdict-9-all.md. No containers. Exit 0 only when every check passes.
`--final` also requires the user-run evidence logs (cloud smoke) to exist."""
import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SERVICES = ["ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service"]


def rd(root: Path, rel: str) -> str:
    f = root / rel
    return f.read_text(encoding="utf-8", errors="ignore") if f.is_file() else ""


def has(root, rel, *needles):
    t = rd(root, rel).lower()
    return bool(t) and all(n.lower() in t for n in needles)


def check(root: Path, final: bool) -> list[tuple[str, bool, str]]:
    r = []

    def add(name, ok, hint=""):
        r.append((name, bool(ok), hint))

    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import secret_scan_evidence as sse
    left = sse.scan(root)
    add("A1 no secret-like literals in source", not left, f"{len(left)} left: run scripts/secret_scan_evidence.py")
    add("A2 docs/evidence/secret-scan.md says CLEAN", "clean - 0 literals" in rd(root, "docs/evidence/secret-scan.md").lower(), "run scripts/secret_scan_evidence.py")
    add("A3 docs/SECRETS.md", has(root, "docs/SECRETS.md", "compose", "kubernetes", "terraform", "ci"))
    ci = rd(root, ".github/workflows/ci.yml")
    lit = [l for l in ci.splitlines() if re.search(r"(?i)(password|token|secret)[\w-]*\s*:\s*[\"']?[A-Za-z0-9]", l) and "${{" not in l and "secrets." not in l]
    add("A4 ci.yml has no literal credential values", bool(ci) and not lit, f"{len(lit)} line(s)")

    tests = "\n".join(p.read_text(encoding="utf-8", errors="ignore") for p in root.glob("*/src/test/**/*.java"))
    add("B1 JSON log test asserts correlationId and traceId", all(k in tests for k in ("correlationId", "traceId")) and re.search(r"(?i)json", tests) is not None)
    add("B2 docs/evidence/structured-logging.md", has(root, "docs/evidence/structured-logging.md", "correlationId", "traceId", "json"))
    add("B3 docs/evidence/correlation-trace.md (one id across gateway, service, Kafka)", has(root, "docs/evidence/correlation-trace.md", "gateway", "kafka"))
    add("B4 docs/evidence/cache-paths.md (placement, invalidation, metric)", has(root, "docs/evidence/cache-paths.md", "placement", "invalidation", "metric"))

    cicd = rd(root, "docs/CI_CD.md")
    jobs = re.findall(r"(?m)^  ([A-Za-z0-9_-]+):\s*$", ci.split("jobs:", 1)[1]) if "jobs:" in ci else []
    add("C1 docs/CI_CD.md names every ci.yml job", bool(cicd) and bool(jobs) and all(j in cicd for j in jobs), "jobs: " + ", ".join(jobs))
    add("C2 contract check is a build step", re.search(r"(?i)contract", ci) is not None)

    readme = rd(root, "README.md").lower()
    for h in ("target users", "success outcomes", "out of scope", "user journeys", "reviewer path", "test inventory"):
        add(f"D README has '{h}'", h in readme)
    add("D README says what is delivered vs designed (cloud)", "designed only" in readme and "emulator" in readme)

    pom = rd(root, "pom.xml")
    add("E1 pom.xml enforces JaCoCo minimum", "jacoco-maven-plugin" in pom and "<minimum>" in pom and "<goal>check</goal>" in pom)
    trace = rd(root, "docs/TRACEABILITY.md")
    ids = set(re.findall(r"\b[A-Z]{1,5}-\d+\b", rd(root, "backlog/BACKLOG.md")))
    add("E2 docs/TRACEABILITY.md covers every backlog id", bool(trace) and all(i in trace for i in ids), f"{len(ids)} ids in backlog")
    add("E3 docs/TESTING.md", has(root, "docs/TESTING.md", "jacoco"))

    for s in SERVICES:
        if (root / s).is_dir():
            add(f"F1 contract test in {s}", any(re.search(r"(?i)contract", p.name) for p in (root / s / "src" / "test").rglob("*.java")))
    pat = rd(root, "docs/06-design-patterns.md")
    names = set(re.findall(r"`([A-Za-z0-9_]+\.java)`", pat))
    existing = {p.name for p in root.rglob("*.java")}
    add("F2 every .java cited in design-patterns exists", bool(pat) and names <= existing, "missing: " + ", ".join(sorted(names - existing)))

    sql = "\n".join(p.read_text(encoding="utf-8", errors="ignore") for p in root.rglob("*.sql") if "init" in p.name.lower() or "db" in p.parent.name.lower())
    add("G1 one database and one login per service", len(re.findall(r"(?i)create\s+database", sql)) >= 4 and len(re.findall(r"(?i)create\s+(role|user)", sql)) >= 4)
    add("G2 docs/DATA.md states database-per-service ownership", has(root, "docs/DATA.md", "database per service"))

    cn = rd(root, "docs/CLOUD_NATIVE.md")
    add("H1 CLOUD_NATIVE.md labels LOCAL/EMULATOR/DESIGNED-ONLY", all(k in cn for k in ("LOCAL", "EMULATOR", "DESIGNED-ONLY")))
    add("H2 scripts/cloud-evidence.ps1", (root / "scripts" / "cloud-evidence.ps1").is_file())
    add("H3 cloud failure behaviour documented", has(root, "docs/evidence/cloud-native.md", "failure", "emulator"))
    add("I1 docs/PROVENANCE.md", has(root, "docs/PROVENANCE.md", "slingshot", "jira", "backlog"))
    if final:
        logs = sorted((root / "logs").glob("cloud-evidence-*.log"))
        add("H4 newest cloud-evidence log has CLOUD SMOKE PASS", bool(logs) and "CLOUD SMOKE PASS" in logs[-1].read_text(encoding="utf-8", errors="ignore"))
    return r


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    ap.add_argument("--final", action="store_true")
    a = ap.parse_args(argv)
    res = check(Path(a.root), a.final)
    for name, ok, hint in res:
        print(("PASS  " if ok else "FAIL  ") + name + ("" if ok or not hint else f"   ({hint})"))
    bad = [n for n, ok, _ in res if not ok]
    print(f"\nVERDICT-9 {'PASS' if not bad else 'FAIL'}: {len(res) - len(bad)}/{len(res)} checks")
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
