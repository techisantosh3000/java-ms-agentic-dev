#!/usr/bin/env python3
"""Writes a random value into each secret that Terraform created (names only), through the AWS CLI.
Values are never printed and never appear on a command line (they go through a temporary file that is removed).
Usage: python scripts/aws/seed_secrets.py [--dry-run] [--tf-dir infra/terraform/emulator] [NAME ...]"""
from __future__ import annotations

import argparse
import json
import os
import secrets
import subprocess
import sys
import tempfile


def run(cmd: list[str]) -> tuple[int, str]:
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
    return p.returncode, p.stdout


def names_from_terraform(tf_dir: str, runner=run) -> list[str]:
    rc, out = runner(["terraform", f"-chdir={tf_dir}", "output", "-json", "secret_names"])
    if rc != 0:
        raise SystemExit("terraform output failed; apply the stack first")
    return json.loads(out)


def seed(names: list[str], dry_run: bool = False, runner=run) -> int:
    failed = 0
    for name in names:
        if dry_run:
            print(f"DRY-RUN would write a random value to {name}")
            continue
        fd, path = tempfile.mkstemp()  # owner-only permissions
        try:
            with os.fdopen(fd, "w") as f:
                f.write(secrets.token_urlsafe(32))
            rc, _ = runner(["aws", "secretsmanager", "put-secret-value", "--secret-id", name,
                            "--secret-string", f"file://{path}"])
        finally:
            os.remove(path)
        print(f"{'seeded' if rc == 0 else f'FAILED (exit {rc})'} {name}")
        failed += rc != 0
    return 1 if failed else 0


def main(argv=None, runner=run) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("names", nargs="*")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--tf-dir", default="infra/terraform/emulator")
    a = ap.parse_args(argv)
    local = ("https://127.0.0.1:", "https://localhost:")
    if not a.dry_run and not os.environ.get("AWS_ENDPOINT_URL", "").startswith(local):
        print("REFUSING: AWS_ENDPOINT_URL is not the local emulator. Run: . .\\scripts\\emulator-env.ps1")
        return 2
    names = a.names or names_from_terraform(a.tf_dir, runner)
    return seed(names, a.dry_run, runner)


if __name__ == "__main__":
    sys.exit(main())
