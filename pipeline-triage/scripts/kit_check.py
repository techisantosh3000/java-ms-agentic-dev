#!/usr/bin/env python3
"""Kit integrity check and self-repair (lessons L15, L16). Run by scripts/doctor.ps1.

Detects, and with --fix repairs where it is safe:
  * UTF-8 BOM in JSON files (Windows PowerShell 5 writes one)            -> fixed
  * mojibake such as a garbled em dash in text files (saved with the wrong encoding)  -> fixed when the round trip is clean
  * kit files that are missing or stale (an update zip was not extracted fully) -> reported with the exact fix
  * non-ASCII characters in .ps1 files (Windows PowerShell 5 reads BOM-less files as ANSI) -> reported

Exit 0 = healthy, 1 = something needs the user (message says what).
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

# path -> substrings that must be present (proves the file is the current version)
MARKERS: dict[str, list[str]] = {
    "CLAUDE.md": ["docs/LESSONS.md"],
    "AGENTS.md": ["docs/LESSONS.md"],
    ".claude/skills/milestone-gate/SKILL.md": ["NEVER run deploy scripts", "m6-live", "m4-verify"],
    "scripts/check_m4.py": ["M4 CHECK"],
    "scripts/gate.ps1": ["allowedTools"],
    "docs/LESSONS.md": ["L14"],
    "docs/RERUN.md": ["run-all.ps1"],
    "docs/ENDPOINTS.md": ["api-explorer"],
    "codegen/prompts/12-notification.md": ["NotificationSecurityTest"],
    "codegen/prompts/13-gateway.md": ["CORS"],
    "codegen/prompts/17-m5-containers.md": [".env.example", "SMOKE TEST PASS"],
    "codegen/prompts/18-m5-k8s-terraform-cicd.md": ["check_images.py"],
    "codegen/prompts/19-m6-observability.md": ["check_targets.py"],
    "codegen/tasks/heal-existing.md": ["setObservationEnabled"],
    "scripts/run-all.ps1": ["doctor.ps1"],
    "scripts/heal.ps1": ["heal-existing.md"],
    "scripts/doctor.ps1": ["kit_check.py"],
    "scripts/evidence.ps1": ["check_credentials.py"],
    "scripts/check_images.py": ["manifest"],
    "scripts/check_targets.py": ["TARGETS"],
    "scripts/check_traces.py": ["TRACE"],
    "scripts/check_credentials.py": ["CREDENTIALS"],
    "scripts/explorer.py": ["ALLOWED"],
    "scripts/package_submission.py": ["SUBMISSION.md"],
    "scripts/explorer.ps1": ["explorer.py"],
    "api-explorer/index.html": ["swagger-ui"],
}
TEXT_EXT = {".md", ".ps1", ".py", ".yml", ".yaml", ".json", ".html", ".csv", ".tf", ".sh", ".txt"}
SKIP_DIRS = {".git", "target", "node_modules", "__pycache__", ".terraform", "logs"}
MOJIBAKE = re.compile("(\u00e2\u20ac|\u00c3[\u0080-\u00bf]|\u00c2[\u00a0-\u00bf])")  # written with escapes so this file never matches itself
BOM = b"\xef\xbb\xbf"


def text_files() -> list[Path]:
    out = []
    for p in ROOT.rglob("*"):
        if p.is_file() and p.suffix in TEXT_EXT and not (set(p.relative_to(ROOT).parts) & SKIP_DIRS):
            out.append(p)
    return out


def try_unmojibake(text: str) -> str | None:
    try:
        fixed = text.encode("cp1252").decode("utf-8")
    except (UnicodeEncodeError, UnicodeDecodeError):
        return None
    return fixed if not MOJIBAKE.search(fixed) else None


def check(fix: bool) -> list[str]:
    problems: list[str] = []
    for path, needles in MARKERS.items():
        f = ROOT / path
        if not f.exists():
            problems.append(f"MISSING  {path}  -> extract the latest kit zip over the repo root (Expand-Archive -Force)")
            continue
        body = f.read_text(encoding="utf-8-sig", errors="replace")
        for n in needles:
            if n not in body:
                problems.append(f"STALE    {path} lacks '{n}'  -> extract the latest kit zip over the repo root (Expand-Archive -Force)")
                break
    for f in text_files():
        rel = f.relative_to(ROOT).as_posix()
        raw = f.read_bytes()
        if f.suffix == ".json" and raw.startswith(BOM):
            if fix:
                f.write_bytes(raw[3:])
                print(f"fixed    BOM removed from {rel}")
            else:
                problems.append(f"BOM      {rel}  -> run doctor.ps1 -Fix")
            continue
        try:
            body = raw.decode("utf-8-sig")
        except UnicodeDecodeError:
            problems.append(f"ENCODING {rel} is not valid UTF-8  -> re-extract the kit zip")
            continue
        if MOJIBAKE.search(body):
            repaired = try_unmojibake(body)
            if repaired is not None and fix:
                f.write_text(repaired, encoding="utf-8", newline="")
                print(f"fixed    mojibake repaired in {rel}")
            elif repaired is not None:
                problems.append(f"MOJIBAKE {rel}  -> run doctor.ps1 -Fix")
            else:
                problems.append(f"MOJIBAKE {rel} cannot be repaired automatically  -> re-extract the kit zip")
        if f.suffix == ".ps1" and re.search(r"[^\x00-\x7f]", body) and not raw.startswith(BOM):
            problems.append(f"NONASCII {rel}: non-ASCII characters in a PowerShell script  -> re-extract the kit zip")
    return problems


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fix", action="store_true")
    a = ap.parse_args(argv)
    problems = check(a.fix)
    for p in problems:
        print(p)
    print("KIT OK" if not problems else f"KIT NEEDS ATTENTION: {len(problems)} problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
