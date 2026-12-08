#!/usr/bin/env python3
"""Gate for the reviewer pack (verdict 14). Usage: python scripts/check_verdict14.py [--root DIR]"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SECTIONS = 8
REQUIRED = ("docs/evidence/test-index.md", "docs/RISKS.md", "docs/EXECUTION_LINKS.md",
            "docs/FAILURE_WALKTHROUGH.md", "docs/TOOLING_EVIDENCE.md", "docs/MIGRATIONS.md")
DB_DOCS = ("docs/DB_TUNING.md", "docs/04-data-storage.md")
# REAL used as a label: a whole table cell, a bold word, or after "label:" / "status:".
REAL_LABEL = re.compile(r"\|\s*\**REAL\**\s*(?=\|)|\*\*REAL(?: [A-Z]+)?\*\*|(?i:label|status)\s*:\s*\**REAL\b|\[REAL\]")
MATRIX = re.compile(r"<!-- risk-matrix -->(.*?)<!-- /risk-matrix -->", re.S)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig", errors="ignore") if path.is_file() else ""


def workflows_pass(root: Path) -> bool:
    done = subprocess.run([sys.executable, str(ROOT / "scripts" / "check_workflows.py"), "--root", str(root)],
                          capture_output=True)
    return done.returncode == 0


def table_rows(text: str) -> list[list[list[str]]]:
    """The Markdown tables of a text, each as rows of cells; an escaped pipe does not split a cell."""
    return [[[cell.strip() for cell in re.split(r"(?<!\\)\|", line.strip().strip("|"))] for line in block.splitlines()]
            for block in re.findall(r"(?:^\|.*(?:\n|$))+", text, re.M)]


def untested_cache_paths(root: Path, reviewer: str) -> list[str]:
    """Cache paths of docs/evidence/cache-paths.md without a test in the cache summary table (section 4)."""
    paths = [match[1] for table in table_rows(read(root / "docs" / "evidence" / "cache-paths.md"))
             if table[0][0] == "Read path" for row in table[2:] if (match := re.search(r"`([^`]+)`", row[0]))]
    if not paths:
        return ["docs/evidence/cache-paths.md lists no cache path"]
    section = re.search(r"^## 4\. .*?(?=^## |\Z)", reviewer, re.M | re.S)
    tested = {row[0].strip("`") for table in table_rows(section[0] if section else "") if "Proving test" in table[0]
              for row in table[2:] if re.search(r"`\w+`", row[table[0].index("Proving test")])}
    return [f"cache path {path}: no test in the cache summary table" for path in paths if path not in tested]


def check(root: Path, workflows=workflows_pass) -> list[str]:
    out = []
    if not re.search(r"\]\(docs/REVIEWER\.md[)#]", read(root / "README.md")):
        out.append("README.md does not link docs/REVIEWER.md")
    reviewer = read(root / "docs" / "REVIEWER.md")
    out += [f"docs/REVIEWER.md lacks section {n}" for n in range(1, SECTIONS + 1)
            if not re.search(rf"^## {n}\. \S", reviewer, re.M)]
    out += [f"{name} is missing" for name in REQUIRED if not (root / name).is_file()]
    out += [f"{name} lacks 'intentionally not used'" for name in DB_DOCS
            if "intentionally not used" not in read(root / name)]
    out += untested_cache_paths(root, reviewer)
    first, second = MATRIX.search(reviewer), MATRIX.search(read(root / "docs" / "TESTING.md"))
    if not first or not second or first[1].strip() != second[1].strip():
        out.append("the risk matrix differs between docs/REVIEWER.md and docs/TESTING.md, or is missing")
    else:
        out += [f"risk matrix: {link} does not exist" for link in re.findall(r"\]\(([^)#]+)\)", first[1])
                if not (root / "docs" / link).is_file()]
    for doc in [*sorted(root.glob("*.md")), *sorted((root / "docs").rglob("*.md"))]:
        out += [f"{doc.relative_to(root).as_posix()}:{n}: uses the label REAL"
                for n, line in enumerate(read(doc).splitlines(), 1) if REAL_LABEL.search(line)]
    if not workflows(root):
        out.append("python scripts/check_workflows.py fails")
    return out


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    findings = check(Path(ap.parse_args(argv).root))
    for finding in findings:
        print("FAIL " + finding)
    print("VERDICT14 " + ("FAIL" if findings else "PASS"))
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
