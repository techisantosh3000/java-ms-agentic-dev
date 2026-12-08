#!/usr/bin/env python3
"""Print line coverage per module from */target/site/jacoco/jacoco.csv (written by mvn verify).

  python scripts/coverage_report.py     # also writes evidence/quality/coverage.md
"""
import csv
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def measure(root: Path) -> dict[str, tuple[int, int]]:
    """Module -> (covered lines, total lines)."""
    found = {}
    for report in sorted(root.glob("*/target/site/jacoco/jacoco.csv")):
        with report.open(encoding="utf-8", newline="") as source:
            rows = list(csv.DictReader(source))
        covered = sum(int(r["LINE_COVERED"]) for r in rows)
        found[report.parts[-5]] = (covered, covered + sum(int(r["LINE_MISSED"]) for r in rows))
    return found


def main() -> int:
    found = measure(ROOT)
    if not found:
        print("no jacoco.csv found: run mvn -B -ntp verify first")
        return 1
    table = ["| module | line coverage | lines covered / total |", "|---|---|---|",
             *[f"| {m} | {100 * c / t:.1f} % | {c} / {t} |" for m, (c, t) in found.items() if t]]
    out = ROOT / "evidence/quality/coverage.md"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(["# Line coverage (JaCoCo)", "", *table, ""]), encoding="utf-8", newline="\n")
    print("\n".join(table))
    return 0


if __name__ == "__main__":
    sys.exit(main())
