#!/usr/bin/env python3
"""Gate for the emulator track (verdict 13). Usage: python scripts/check_verdict13.py [--root DIR]"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
_ADDRESS = re.compile(r"\baws_[a-z0-9_]+\.[a-z0-9_]+")
_EVIDENCE = re.compile(r"evidence/emulator/[\w.\-]+\.log")


def docs(root: Path) -> list[Path]:
    found = list((root / "docs").rglob("*.md")) + [root / "README.md"]
    return sorted(p for p in found if p.is_file())


def repo_files(root: Path) -> list[str]:
    """Files git would commit or the packager would see. Ignored local state is not part of the repo tree."""
    if (root / ".git").exists():
        out = subprocess.run(["git", "-C", str(root), "ls-files", "-co", "--exclude-standard", "-z"],
                             capture_output=True, check=True).stdout
        return [p for p in out.decode("utf-8", "replace").split("\0") if p and (root / p).is_file()]
    return [p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file()]


def proven(root: Path, line: str) -> bool:
    """An EMULATOR resource row names a log that shows every resource address in the row as applied."""
    logs = [root / m for m in _EVIDENCE.findall(line) if (root / m).is_file()]
    text = "".join(p.read_text(encoding="utf-8-sig", errors="ignore") for p in logs)
    applied = all(re.search(re.escape(a) + r"(\[[^\]]*\])?(: Creation complete|\s*$)", text, re.M)
                  for a in _ADDRESS.findall(line))
    return bool(logs) and applied and "STAGE FAIL" not in text


def check(root: Path) -> list[str]:
    out: list[str] = []
    readme = root / "README.md"
    if not readme.is_file() or "AWS emulator IaC" not in readme.read_text(encoding="utf-8-sig"):
        out.append('README.md lacks the "AWS emulator IaC" section')
    for doc in docs(root):
        rel = doc.relative_to(root).as_posix()
        for n, line in enumerate(doc.read_text(encoding="utf-8-sig", errors="ignore").splitlines(), 1):
            if re.search(r"\bREAL\b", line):
                out.append(f"{rel}:{n}: uses the label REAL")
            if line.startswith("|") and _ADDRESS.search(line) and re.search(r"\|\s*\**EMULATOR\**\s*\|", line) \
                    and not proven(root, line):
                out.append(f"{rel}:{n}: resource labelled EMULATOR without an apply log under evidence/emulator/")
    if not list((root / "evidence-archive").glob("*/MANIFEST.json")):
        out.append("evidence-archive/*/MANIFEST.json is missing")
    for name in repo_files(root):
        base = name.rsplit("/", 1)[-1]
        if ".tfstate" in base or base in ("ca.pem", "emulator_credentials"):
            out.append(f"{name}: must not be in the repository tree")
    return out


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    findings = check(Path(ap.parse_args(argv).root))
    for f in findings:
        print("FAIL " + f)
    print("VERDICT13 " + ("FAIL" if findings else "PASS"))
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
