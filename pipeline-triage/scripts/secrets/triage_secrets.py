#!/usr/bin/env python3
"""Create, check and rotate the runtime secrets in .run/secrets. No command ever prints a value.

  init              create every missing secret of config/secrets.manifest.yaml (existing files are kept)
  list              names, source and age
  verify            every secret has a file and generated ones meet the strength rule
  rotate NAME|--all write a new value and append timestamp, name and salted fingerprint to rotation.log

A rotated value must also be changed where it is accepted (database role, Keycloak client): see
docs/SECRET_LEAK_RUNBOOK.md and scripts/rotate_drill.py.
"""
import argparse
import getpass
import hashlib
import os
import secrets
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import manifest  # noqa: E402

STORE = manifest.ROOT / ".run" / "secrets"
MIN_LENGTH = 32
MIN_DISTINCT = 8


def restrict(path: Path):
    """Owner-only access: mode 600 (700 for a directory) on POSIX, an owner-only ACL on Windows."""
    if os.name == "nt":
        user = "\\".join(filter(None, [os.environ.get("USERDOMAIN"), getpass.getuser()]))
        rights = "(OI)(CI)F" if path.is_dir() else "F"
        subprocess.run(["icacls", str(path), "/inheritance:r", "/grant:r", f"{user}:{rights}"],
                       check=True, capture_output=True)
    else:
        os.chmod(path, 0o700 if path.is_dir() else 0o600)


def generate() -> str:
    return secrets.token_hex(24)


def strong(value: str) -> bool:
    return len(value) >= MIN_LENGTH and len(set(value)) >= MIN_DISTINCT


def write(path: Path, value: str):
    """Writes in place: a container that bind-mounts the file keeps seeing the same file."""
    if not path.exists():
        path.touch(mode=0o600)
        restrict(path)
    path.write_bytes(value.encode("utf-8"))


def fingerprint(value: str, salt: bytes) -> str:
    return hashlib.sha256(value.encode("utf-8") + salt).hexdigest()[:8]


def new_value(name: str, from_env: bool) -> str:
    """from_env: the value a CI job already generated and masked (scripts/ci/gen_ci_secrets.sh)."""
    if not from_env:
        return generate()
    value = os.environ.get(name, "")
    if not strong(value):
        raise ValueError(f"{name}: environment variable is missing or too weak")
    return value


def init(store=STORE, entries=None, from_env=False) -> list:
    entries = manifest.local(entries or manifest.load())
    if not store.is_dir():
        store.mkdir(parents=True)
        restrict(store)
    created = []
    for entry in entries:
        path = store / entry["name"]
        if not path.exists():
            # An external value cannot be generated: an empty file means "not configured".
            write(path, new_value(entry["name"], from_env) if entry["source"] == "generated" else "")
            created.append(entry["name"])
    return created


def verify(store=STORE, entries=None) -> list:
    problems = []
    for entry in manifest.local(entries or manifest.load()):
        path = store / entry["name"]
        if not path.is_file():
            problems.append(f"{entry['name']}: no file")
        elif entry["source"] == "generated" and not strong(path.read_text(encoding="utf-8")):
            problems.append(f"{entry['name']}: too weak")
    return problems


def log_rotation(store, name, new_fingerprint):
    stamp = datetime.now(timezone.utc).isoformat(timespec="seconds")
    with open(store.parent / "rotation.log", "a", encoding="utf-8") as log:
        log.write(f"{stamp} {name} {new_fingerprint}\n")


def rotate(names, store=STORE, entries=None, salt=None) -> list:
    """Returns (name, old fingerprint, new fingerprint); one random salt per run, never stored."""
    known = {e["name"]: e for e in entries or manifest.load()}
    for name in names:
        if name not in known:
            raise ValueError(f"unknown secret: {name}")
        if known[name]["source"] != "generated":
            raise ValueError(f"{name} is external: revoke it at the provider and write the new value yourself")
    salt = salt or secrets.token_bytes(16)
    results = []
    for name in names:
        path = store / name
        old = path.read_text(encoding="utf-8") if path.is_file() else ""
        value = generate()
        write(path, value)
        results.append((name, fingerprint(old, salt), fingerprint(value, salt)))
        log_rotation(store, name, results[-1][2])
    return results


def main(argv=None, store=STORE) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("init", "list", "verify"):
        sub = commands.add_parser(name)
        if name == "init":
            sub.add_argument("--from-env", action="store_true", help="take generated values from the environment")
    rot =commands.add_parser("rotate")
    rot.add_argument("name", nargs="?")
    rot.add_argument("--all", action="store_true")
    args = parser.parse_args(argv)
    entries = manifest.local(manifest.load())
    if args.command == "init":
        created = init(store, entries, args.from_env)
        print(f"created {len(created)} secret file(s), kept {len(entries) - len(created)}: {store}")
    elif args.command == "list":
        for entry in entries:
            path = store / entry["name"]
            age = f"{int((time.time() - path.stat().st_mtime) // 86400)}d" if path.is_file() else "missing"
            print(f"{entry['name']:28} {entry['source']:10} age={age}")
    elif args.command == "verify":
        problems = verify(store, entries)
        for problem in problems:
            print(problem)
        print("SECRETS VERIFY " + ("FAIL" if problems else f"PASS ({len(entries)} secrets)"))
        return 1 if problems else 0
    else:
        if bool(args.name) == args.all:
            parser.error("give one NAME or --all")
        names = [e["name"] for e in entries if e["source"] == "generated"] if args.all else [args.name]
        try:
            for name, _, new in rotate(names, store, entries):
                print(f"rotated {name} fingerprint={new}")
        except ValueError as error:
            print(error, file=sys.stderr)
            return 2
        print("Now apply the new value where it is accepted (docs/SECRET_LEAK_RUNBOOK.md) and restart consumers.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
