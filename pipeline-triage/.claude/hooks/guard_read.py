#!/usr/bin/env python3
"""PreToolUse hook for Read: blocks token-heavy reads (build output, VCS internals, big files).
Exit code 2 = block; stderr is shown to Claude with the reason."""
from __future__ import annotations

import json, os, sys

MAX_BYTES = 200_000
BLOCKED_DIRS = ("/target/", "/.git/", "/node_modules/", "/build/", "/.terraform/")
ALLOWED_IN_TARGET = ("/surefire-reports/", "/failsafe-reports/")


def check(path: str) -> str | None:
    p = "/" + path.replace("\\", "/").lstrip("/")
    if any(d in p for d in BLOCKED_DIRS) and not any(a in p for a in ALLOWED_IN_TARGET):
        return f"Blocked: {path} is build/VCS output. Read only surefire/failsafe reports, or grep for the error."
    if p.endswith(".log") or "/codegen/logs/" in p:
        return f"Blocked: {path} is a log. Use grep/tail for the relevant lines instead of reading it whole."
    try:
        if os.path.getsize(path) > MAX_BYTES:
            return f"Blocked: {path} is larger than {MAX_BYTES // 1000} KB. Use Grep or read a line range (offset/limit)."
    except OSError:
        pass
    return None


def main() -> int:
    try:
        data = json.load(sys.stdin)
    except json.JSONDecodeError:
        return 0
    ti = data.get("tool_input") or {}
    path = ti.get("file_path") or ""
    if not path or ti.get("limit"):  # ranged reads are fine
        return 0
    reason = check(path)
    if reason:
        print(reason, file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
