#!/usr/bin/env python3
"""Fail when a workflow, CI script, compose file or realm export holds a literal secret.

  python scripts/check_workflows.py            # exit 0 = clean, 1 = findings

Prints file:line:rule only, never the value.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GLOBS = (".github/**/*", "scripts/ci/**/*", "docker-compose*.y*ml", "compose*.y*ml", "infra/**/docker-compose*.y*ml",
         "infra/**/*realm*.json")

_ASSIGN = re.compile(r"(?i)(?:pass(?:word|wd)?|secret|token|api[_-]?key|credential|sonar\.login)s?[\"']?\s*[:=](?!=)\s*(.*)")
_FLAG = re.compile(r"(?i)(?<![\w-])--(?:password|token|secret|api-key)[ \t]+(?!-)(\S+)")
_SHORT_P = re.compile(r"(?<![\w-])-p(?!l(?:\s|$))(?!\d+(?::\d+)?(?:\s|$))([^\s=-]\S*)")
_BEARER = re.compile(r"(?i)Authorization[\"']?\s*:\s*[\"']?Bearer\s+(\S+)")
_URL = re.compile(r"[a-z][a-z0-9+.-]*://[^\s/:@\"']*:([^\s/@\"']+)@")
_HEX = re.compile(r"(?<!\w)[0-9a-fA-F]{20,}(?!\w)")
_B64 = re.compile(r"(?<![\w+/=-])[A-Za-z0-9+/]{20,}={0,2}(?![\w+/=-])")
_PINNED_ACTION = re.compile(r"uses:\s*\S+@[0-9a-f]{40}")
# A reference, not a value: ${{ x }}, $VAR, $env:VAR, ${VAR}, ${VAR:?msg}, ${VAR:-}, $(command).
_REFERENCE = re.compile(r"\$\{\{[^}]*\}\}|\$(?:env:)?[A-Za-z_]\w*|\$\{[A-Za-z_]\w*(?::?\?[^}]*|:?-)?\}|\$\(.*\)")
_HARMLESS = {"", "true", "false", "null", "read", "write", "none", "[", "{", "[]", "{}", "|", ">"}


def _is_literal(rest: str) -> bool:
    if re.match(r"[\[{](?=$|[\s\"\[{\]}])", rest.strip()):    # a JSON or YAML container, not a value
        return False
    value = rest.strip().lstrip("\"'")
    if value.startswith("#"):
        return False
    ref = _REFERENCE.match(value)
    if ref:
        value = value[ref.end():]
        # Anything glued to the reference other than closing punctuation is literal text.
        return bool(value) and value[0] not in "\"' \t,;)]}"
    return value.split(" ")[0].rstrip("\"',;") not in _HARMLESS


def check_line(line: str) -> list[str]:
    found = []
    for rule, rx in (("assignment", _ASSIGN), ("flag", _FLAG), ("-p flag", _SHORT_P), ("bearer", _BEARER),
                     ("url password", _URL)):
        # In a comment, several words after "credentials:" are prose; a single token is still reported.
        prose = line.lstrip().startswith("#")
        if any(_is_literal(m.group(1)) and not (prose and " " in m.group(1).strip()) for m in rx.finditer(line)):
            found.append(rule)
    text = _PINNED_ACTION.sub("", line)
    if _HEX.search(text):
        found.append("hex literal")
    if any(all(re.search(c, m.group()) for c in ("[a-z]", "[A-Z]", "[0-9]")) for m in _B64.finditer(text)):
        found.append("base64 literal")
    return found


def realm_findings(text: str) -> list[str]:
    """User passwords and client secrets of a realm export must be ${ENV} placeholders."""
    realm = json.loads(text)
    values = [("client secret", c["secret"]) for c in realm.get("clients", []) if "secret" in c]
    values += [("user password", cred[key]) for user in realm.get("users", [])
               for cred in user.get("credentials", []) for key in ("value", "secretData") if key in cred]
    return [kind for kind, value in values if not re.fullmatch(r"\$\{[A-Za-z_]\w*\}", str(value))]


def files(root: Path) -> list[Path]:
    return sorted({p for g in GLOBS for p in root.glob(g) if p.is_file() and "__pycache__" not in p.parts})


def check(root: Path) -> list[str]:
    hits = []
    for path in files(root):
        rel = path.relative_to(root).as_posix()
        text = path.read_text(encoding="utf-8", errors="replace")
        for number, line in enumerate(text.splitlines(), 1):
            hits += [f"{rel}:{number}: {rule}" for rule in check_line(line)]
        if path.suffix == ".json" and "realm" in path.name:
            hits += [f"{rel}: literal {kind}" for kind in realm_findings(text)]
    return hits


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=str(ROOT))
    root = Path(ap.parse_args(argv).root).resolve()
    scanned, hits = files(root), check(root)
    for hit in hits:
        print(hit)
    if not scanned:
        print("WORKFLOW SECRET CHECK FAIL (no files found)")
        return 1
    print(f"WORKFLOW SECRET CHECK {'FAIL' if hits else 'PASS'} ({len(hits)} findings in {len(scanned)} files)")
    return 1 if hits else 0


if __name__ == "__main__":
    sys.exit(main())
