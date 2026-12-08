#!/usr/bin/env python3
"""Write docs/evidence/test-index.md from the report files and logs that exist. Reads only; invents nothing.

  python scripts/gen_test_index.py

A date is the one written inside the file or its name; otherwise it is the time the file was written.
"""
from __future__ import annotations

import datetime
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = "docs/evidence/test-index.md"
HEADER = "| suite | command | tests | failures | date | link |\n|---|---|---|---|---|---|"
UNIT = "mvn -B -ntp -q test"
VERIFY = "mvn -B -ntp -q verify"
MARKER = re.compile(r"^(RESULT: (?:PASS|FAIL)|(?:M4 CHECK|CLOUD SMOKE|SMOKE TEST|TRACE|CREDENTIALS|TARGETS) (?:PASS|FAIL)"
                    r"|BUILD (?:SUCCESS|FAILURE))|^\[INFO\] (BUILD (?:SUCCESS|FAILURE))", re.M)


def modules(root: Path) -> list[Path]:
    return sorted(p.parent for p in root.glob("*/pom.xml"))


def written(path: Path) -> str:
    return datetime.date.fromtimestamp(path.stat().st_mtime).isoformat()


def read(path: Path) -> str:
    data = path.read_bytes()
    return data.decode("utf-16" if data[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8-sig", errors="replace")


def row(suite, command, tests, failures, date, target) -> str:
    link = f"[{Path(target).name or target}](../../{target})" if target else "none"
    return f"| {suite} | `{command}` | {tests} | {failures} | {date} | {link} |"


def xml_suites(module: Path, folder: str) -> list[dict]:
    out = []
    for path in sorted((module / "target" / folder).glob("TEST-*.xml")):
        top = ET.parse(path).getroot()
        out.append({"name": top.get("name", path.stem), "tests": int(top.get("tests", 0)),
                    "failures": int(top.get("failures", 0)) + int(top.get("errors", 0)),
                    "skipped": int(top.get("skipped", 0)), "date": written(path)})
    return out


def totals(suites: list[dict]) -> tuple[str, int, str]:
    skipped = sum(s["skipped"] for s in suites)
    tests = str(sum(s["tests"] for s in suites)) + (f" ({skipped} skipped)" if skipped else "")
    dates = sorted({s["date"] for s in suites})
    return tests, sum(s["failures"] for s in suites), dates[0] if len(dates) == 1 else f"{dates[0]} to {dates[-1]}"


def report_rows(root: Path) -> list[str]:
    rows, named = [], {"Contract tests": ("Contract", []), "Migration tests": ("Migration", [])}
    for module in modules(root):
        for folder, label, command in (("surefire-reports", "unit (surefire)", UNIT),
                                       ("failsafe-reports", "integration (failsafe)", VERIFY)):
            suites = xml_suites(module, folder)
            source = f"{module.name}/src/test"
            if suites:
                rows.append(row(f"{module.name} {label}", f"{command} -pl {module.name} -am", *totals(suites), source))
            for wanted, found in named.values():
                found += [dict(s, module=module.name, command=command) for s in suites
                          if wanted in s["name"].rsplit(".", 1)[-1]]
    for title, (_, found) in named.items():
        if not found:
            rows.append(row(title, VERIFY, "no report file", "-", "-", None))
        for s in found:
            rows.append(row(f"{title}: {s['module']} {s['name'].rsplit('.', 1)[-1]}", f"{s['command']} -pl {s['module']} -am",
                            *totals([s]), f"{s['module']}/src/test"))
    return rows


def cucumber_rows(root: Path) -> list[str]:
    rows = []
    for module in modules(root):
        path = module / "target" / "cucumber.json"
        if not path.is_file():
            continue
        scenarios = [e for f in json.loads(read(path)) for e in f.get("elements", []) if e.get("type") == "scenario"]
        failed = sum(any(step.get("result", {}).get("status") != "passed" for step in s.get("steps", []))
                     for s in scenarios)
        rows.append(row(f"{module.name} Cucumber scenarios", f"{UNIT} -pl {module.name} -am", len(scenarios), failed,
                        written(path), f"{module.name}/src/test/resources/features"))
    return rows or [row("Cucumber", UNIT, "no report file", "-", "-", None)]


def coverage_rows(root: Path) -> list[str]:
    rows = []
    for module in modules(root):
        path = module / "target" / "site" / "jacoco" / "jacoco.csv"
        if not path.is_file():
            continue
        lines = read(path).splitlines()
        head = lines[0].split(",")
        missed, covered = (sum(int(l.split(",")[head.index(c)]) for l in lines[1:] if l)
                           for c in ("LINE_MISSED", "LINE_COVERED"))
        if missed + covered:
            rows.append(f"| {module.name} | {100 * covered / (missed + covered):.1f} % | {covered} of {missed + covered} "
                        f"| {written(path)} |")
    return rows


def data_rows(root: Path) -> list[str]:
    folder, rows = root / "docs" / "evidence" / "data", []
    for path in sorted(folder.glob("*.md")):
        text = read(path)
        stamp = re.search(r"(?:Captured|Run) (\d{4}-?\d{2}-?\d{2})", text)
        date = stamp[1] if stamp else written(path)
        if len(date) == 8:
            date = f"{date[:4]}-{date[4:6]}-{date[6:]}"
        verdict = re.search(r"(?:RESULT: \w+|Table rows: \d+\. Verdict: [^.\n]+)", text)
        command = ("python scripts/backup_restore_drill.py" if path.name == "backup-restore.md"
                   else "python scripts/data_evidence.py")
        rows.append(row(f"data: {path.stem} ({verdict[0] if verdict else 'listing'})", command, "-", "-", date,
                        path.relative_to(root).as_posix()))
    return rows or [row("data evidence", "python scripts/data_evidence.py", "no file", "-", "-", None)]


def log_facts(path: Path) -> tuple[str, str, str, str]:
    """(markers, tests, failures, date) as the log states them; the last marker of each kind wins."""
    text = read(path)
    last: dict[str, str] = {}
    for match in MARKER.finditer(text):
        value = match[1] or match[2]
        last[value.rsplit(" ", 1)[0]] = value
    tests, failures = "not stated", "not stated"
    smoke = re.findall(r"^(\d+) passed, (\d+) failed", text, re.M)
    maven = re.findall(r"^TESTS (PASS|FAIL): (\d+) run", text, re.M)
    if smoke:
        passed, failed = map(int, smoke[-1])
        tests, failures = str(passed + failed), str(failed)
    elif maven:
        tests, failures = maven[-1][1], "0" if maven[-1][0] == "PASS" else "see log"
    stamp = re.search(r"(20\d{6})-\d{4}", path.name) or re.search(r"^date: (\d{4}-\d{2}-\d{2})", text, re.M)
    date = written(path) if not stamp else stamp[1]
    if len(date) == 8:
        date = f"{date[:4]}-{date[4:6]}-{date[6:]}"
    return "; ".join(sorted(last.values())) or "no result line", tests, failures, date


def log_rows(root: Path) -> list[str]:
    rows = []
    for kind, pattern, command in (("M4", "m4-verify-*.log", "scripts/evidence.ps1 -M4"),
                                   ("M5", "m5-deploy-*.log", "scripts/evidence.ps1 -M5"),
                                   ("M6", "m6-live-*.log", "scripts/evidence.ps1 -M6")):
        logs = sorted((root / "logs").glob(pattern))
        if not logs:
            rows.append(row(f"{kind} log", command, "no log", "-", "-", None))
            continue
        chosen = [("newest", logs[-1])]
        passing = [p for p in logs if re.search("PASS", log_facts(p)[0]) and "FAIL" not in log_facts(p)[0]]
        if passing and passing[-1] != logs[-1]:
            chosen.append(("newest without a FAIL line", passing[-1]))
        for label, path in chosen:
            markers, tests, failures, date = log_facts(path)
            rows.append(row(f"{kind} {label}: {markers}", command, tests, failures, date,
                            path.relative_to(root).as_posix()))
    for path in sorted((root / "evidence" / "deploy").glob("smoke-*.log")):
        markers, tests, failures, date = log_facts(path)
        rows.append(row(f"deploy smoke: {markers}", "python scripts/smoke_test.py", tests, failures, date,
                        path.relative_to(root).as_posix()))
    return rows


def manifest_lines(root: Path) -> list[str]:
    found = sorted((root / "evidence-archive").glob("*/MANIFEST.json"))
    if not found:
        return ["No `evidence-archive/*/MANIFEST.json` exists in this working copy, so no archived run is indexed."]
    out = []
    for path in found:
        data = json.loads(read(path))
        files = data.get("files", []) if isinstance(data, dict) else data
        rel = path.relative_to(root).as_posix()
        out.append(f"- [{rel}](../../{rel}): {len(files)} files, written {written(path)}")
    return out


def render(root: Path) -> str:
    lines = ["# Test status index", "",
             "Generated by `python scripts/gen_test_index.py`; do not edit by hand. Report files under `target/` are "
             "not in the repository: their rows link to the test sources.", "",
             "Not indexed: the frontend tests (`npm test` in `frontend/`) and the Python tests leave no report file.", "",
             "## Build reports", "", HEADER, *report_rows(root), *cucumber_rows(root), "",
             "## Line coverage (JaCoCo)", "", "| module | line coverage | lines covered | date |", "|---|---|---|---|",
             *coverage_rows(root), "",
             "## Data evidence", "", HEADER, *data_rows(root), "",
             "## Milestone and deployment logs", "", HEADER, *log_rows(root), "",
             "## Archived evidence", "", *manifest_lines(root)]
    return "\n".join(lines) + "\n"


def main() -> int:
    (ROOT / OUT).write_text(render(ROOT), encoding="utf-8", newline="\n")
    print(f"wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
