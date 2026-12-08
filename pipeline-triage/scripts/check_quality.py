#!/usr/bin/env python3
"""Fail when a quality gate, document or evidence file is missing.

  python scripts/check_quality.py

It checks that things are configured and present; it does not run the gates and does not judge their results.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

# gate -> (marker in the parent pom, marker in the CI workflow)
GATES = {
    "Spotless": ("spotless-maven-plugin", r"spotless"),
    "Checkstyle": ("maven-checkstyle-plugin", r"checkstyle"),
    "SpotBugs": ("spotbugs-maven-plugin", r"spotbugs"),
    "dependency-check": ("dependency-check-maven", r"dependency-check-maven"),
    "ArchUnit": ("archunit", r"ArchitectureTest"),
    "PIT": ("pitest-maven", r"pitest"),
    "JaCoCo": ("jacoco-maven-plugin", r"jacoco"),
}
DOCS = ["docs/CODE_QUALITY.md", "docs/DATA.md", "docs/TESTING.md"]
EVIDENCE = [f"docs/evidence/data/{name}" for name in (
    "row-counts.md", "indexes.md", "explain-incident-by-tenant-status.md", "explain-diagnosis-by-incident.md",
    "explain-remediation-by-incident.md", "explain-notification-by-incident.md", "backup-restore.md")]


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def problems(root: Path) -> list[str]:
    found = []
    pom = re.sub(r"<!--.*?-->", "", read(root / "pom.xml"), flags=re.S)
    ci = "\n".join(l for l in read(root / ".github/workflows/ci.yml").splitlines() if not l.lstrip().startswith("#"))
    for gate, (in_pom, in_ci) in GATES.items():
        if in_pom not in pom:
            found.append(f"{gate}: not in the parent pom.xml")
        if not re.search(in_ci, ci):
            found.append(f"{gate}: not in .github/workflows/ci.yml")
    found += [f"missing document: {p}" for p in DOCS if not (root / p).is_file()]
    found += [f"missing data evidence: {p}" for p in EVIDENCE if not (root / p).is_file()]
    drill = read(root / "docs/evidence/data/backup-restore.md")
    if drill and "RESULT: PASS" not in drill:
        found.append("backup and restore drill: the recorded result is not PASS")

    patterns = read(root / "docs/06-design-patterns.md")
    classes = {p.stem for p in root.glob("*/src/*/java/**/*.java")}
    table = patterns.split("| Pattern |", 1)[-1].split("\n## ", 1)[0]
    for row in (l for l in table.splitlines() if l.startswith("| **")):
        cited = re.findall(r"`(\w+)\.java`", row)
        name = row.split("|")[1].strip(" *")
        if not cited:
            found.append(f"design pattern {name}: cites no class in backticks")
        found += [f"design pattern {name}: class {c} does not exist" for c in cited if c not in classes]

    trace = read(root / "docs/TRACEABILITY.md")
    if "## Gaps" not in trace:
        found.append("docs/TRACEABILITY.md: no Gaps section")
    found += [f"traceability gap without justification: {l[2:]}" for l in trace.split("## Gaps")[-1].splitlines()
              if "## Gaps" in trace and l.startswith("- ") and "Justified:" not in l]
    return found


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    found = problems(Path(ap.parse_args(argv).root))
    for line in found:
        print(f"- {line}")
    print("QUALITY " + (f"FAIL ({len(found)} problems)" if found else "PASS"))
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
