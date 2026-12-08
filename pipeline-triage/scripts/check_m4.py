#!/usr/bin/env python3
"""M4 evidence: reads the reports `mvn verify` leaves behind and prints PASS/FAIL lines the gate parses (lesson L6).

  python scripts/check_m4.py [--min-coverage 60]
Checks (all must pass):
  TESTS        every surefire/failsafe report: zero failures and errors, at least one test run
  INTEGRATION  at least one *IT class (Testcontainers) ran, none failed
  BDD          at least one Cucumber/BDD class ran, none failed, and .feature files exist
  COVERAGE     JaCoCo instruction coverage >= --min-coverage for EVERY module that has main code
Prints `M4 CHECK PASS` or `M4 CHECK FAIL` last. Exit 0 only on PASS.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SUMMARY = re.compile(r"Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+)")
BDD_NAME = re.compile(r"cucumber|bdd|feature", re.I)


def modules(root: Path) -> list[Path]:
    return sorted(p.parent.parent for p in root.glob("*/src/main") if p.is_dir())


def read_reports(root: Path) -> list[tuple[str, str, int, int, int, int]]:
    """(module, class file, run, failures, errors, skipped) for every surefire and failsafe text report."""
    out = []
    for kind in ("surefire-reports", "failsafe-reports"):
        for f in sorted(root.glob(f"*/target/{kind}/*.txt")):
            m = SUMMARY.search(f.read_text(encoding="utf-8", errors="ignore"))
            if m:
                run, fail, err, skip = map(int, m.groups())
                out.append((f.parts[-4], f.name, run, fail, err, skip))
    return out


def coverage(root: Path) -> dict[str, float | None]:
    result: dict[str, float | None] = {}
    for mod in modules(root):
        csv = mod / "target" / "site" / "jacoco" / "jacoco.csv"
        if not csv.exists():
            csv2 = mod / "target" / "site" / "jacoco-aggregate" / "jacoco.csv"
            csv = csv2 if csv2.exists() else csv
        if not csv.exists():
            result[mod.name] = None
            continue
        covered = missed = 0
        for row in csv.read_text(encoding="utf-8", errors="ignore").splitlines()[1:]:
            c = row.split(",")
            if len(c) > 4 and c[3].isdigit() and c[4].isdigit():
                missed += int(c[3])
                covered += int(c[4])
        result[mod.name] = 100.0 * covered / (covered + missed) if covered + missed else None
    return result


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--min-coverage", type=float, default=60.0)
    ap.add_argument("--root", default=str(ROOT))
    a = ap.parse_args(argv)
    root = Path(a.root)
    reps = read_reports(root)
    ok = True

    run = sum(r[2] for r in reps)
    bad = [r for r in reps if r[3] or r[4]]
    unit = sum(r[2] for r in reps if not r[1].endswith("IT.txt") and not BDD_NAME.search(r[1]))
    its = [r for r in reps if r[1].endswith("IT.txt")]
    bdd = [r for r in reps if BDD_NAME.search(r[1])]
    tests_ok = run > 0 and not bad
    ok &= tests_ok
    print(f"TESTS {'PASS' if tests_ok else 'FAIL'}: {run} run in {len(reps)} report files (unit {unit}, integration {sum(r[2] for r in its)}, bdd {sum(r[2] for r in bdd)})"
          + ("" if tests_ok or not bad else "; failing: " + ", ".join(f"{r[0]}/{r[1]}" for r in bad[:5])))

    it_ok = bool(its) and not any(r[3] or r[4] for r in its) and sum(r[2] for r in its) > 0
    ok &= it_ok
    print(f"INTEGRATION {'PASS' if it_ok else 'FAIL'}: {sum(r[2] for r in its)} tests in {len(its)} *IT classes"
          + ("" if it_ok else " (none ran: Docker must be running; `mvn verify` runs them, `mvn test` does not)"))

    features = list(root.glob("*/src/test/resources/**/*.feature"))
    bdd_ok = bool(bdd) and bool(features) and not any(r[3] or r[4] for r in bdd) and sum(r[2] for r in bdd) > 0
    ok &= bdd_ok
    print(f"BDD {'PASS' if bdd_ok else 'FAIL'}: {len(features)} feature files, {sum(r[2] for r in bdd)} scenarios/tests run"
          + ("" if bdd_ok else " (no Cucumber report found or a scenario failed)"))

    cov = coverage(root)
    print(f"{'module':24} coverage")
    low = []
    for mod, pct in cov.items():
        print(f"{mod:24} {'no jacoco report' if pct is None else f'{pct:5.1f}%'}")
        if pct is None or pct < a.min_coverage:
            low.append(mod)
    cov_ok = bool(cov) and not low
    ok &= cov_ok
    known = [p for p in cov.values() if p is not None]
    if known:
        msg = f"COVERAGE {'PASS' if cov_ok else 'FAIL'}: {len(cov)} modules, minimum {min(known):.1f}% (required {a.min_coverage:.0f}%)"
        if low:
            msg += "; below threshold or missing: " + ", ".join(low)
    else:
        msg = "COVERAGE FAIL: no JaCoCo reports found (run mvn verify)"
    print(msg)
    print("M4 CHECK PASS" if ok else "M4 CHECK FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
