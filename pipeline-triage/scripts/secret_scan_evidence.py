#!/usr/bin/env python3
"""Scan the SOURCE tree with the same rules the packager uses and write docs/evidence/secret-scan.md.
Never prints or stores a value: only file, line and rule. Exit 0 = clean, 1 = literals remain."""
import argparse
import datetime as dt
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import package_submission as ps  # noqa: E402


def scan(root: Path) -> list[tuple[str, int, str]]:
    rows = []
    for rel in ps.collect(root):
        src = root / rel
        if src.suffix.lower() in ps.TEXT_EXT and src.stat().st_size <= 1_000_000:
            h: list = []
            ps.mask_secrets(ps.scan_view(rel, src.read_text(encoding="utf-8", errors="ignore")), h, src.suffix)
            rows += [(rel.as_posix(), ln, rule) for ln, rule in h]
    return rows


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ps.ROOT))
    a = ap.parse_args(argv)
    root = Path(a.root)
    rows = scan(root)
    extra = "not installed (optional; the built-in rules above are the evidence)"
    if shutil.which("gitleaks"):
        r = subprocess.run(["gitleaks", "detect", "--no-git", "--source", str(root), "--redact", "--no-banner"], capture_output=True, text=True)
        extra = f"gitleaks exit code {r.returncode} (0 = no leaks)"
    out = root / "docs" / "evidence" / "secret-scan.md"
    out.parent.mkdir(parents=True, exist_ok=True)
    lines = ["# Secret scan evidence", "",
             f"Generated {dt.date.today()} by `scripts/secret_scan_evidence.py` over the files that go into the submission.", "",
             "Rules: quoted and bare `name = literal` for password/secret/token/key/bearer/jwt names, `${VAR:-literal}` defaults, env lookups with literal "
             "defaults, Terraform variable defaults, bearer and Authorization literals, JWTs, long token-like strings, and cloud key formats.", "",
             f"Result: **{'CLEAN - 0 literals' if not rows else str(len(rows)) + ' literal(s) remain'}**", "", f"Second scanner: {extra}", ""]
    if rows:
        lines += ["| File | Line | Rule |", "|---|---|---|"] + [f"| {f} | {n} | {r} |" for f, n, r in rows]
    else:
        lines += ["Runtime secrets come only from environment variables, Kubernetes Secrets and Terraform sensitive/random values (see docs/SECRETS.md)."]
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    for f, n, r in rows[:50]:
        print(f"{f}:{n}: {r}")
    print("SECRET SCAN " + ("PASS (0 literals)" if not rows else f"FAIL ({len(rows)} literals)") + f" -> {out.relative_to(root)}")
    return 0 if not rows else 1


if __name__ == "__main__":
    sys.exit(main())
