#!/usr/bin/env python3
"""Service boundary check: no service imports another service, depends on its artifact, or touches its database schema.

Only triage-common may be shared. Writes the result table of docs/ARCHITECTURE_NOTE.md (--check: verify).
"""
import re
import sys

from doclib import ROOT, block, finish, read, table

DOC = "docs/ARCHITECTURE_NOTE.md"
# module folder -> (java package below com.publicissapient.triage, database schema or None)
SERVICES = {
    "ingestion-service": ("ingestion", "ingestion"),
    "incident-service": ("incident", "incident"),
    "diagnosis-service": ("diagnosis", "diagnosis"),
    "remediation-service": ("remediation", "remediation"),
    "notification-service": ("notification", "notification"),
    "api-gateway": ("gateway", None),
    "bff": ("bff", None),
}


def check_service(root, name):
    source = root / name / "src"
    others = {m: v for m, v in SERVICES.items() if m != name}
    packages = "|".join(v[0] for v in others.values())
    schemas = "|".join(v[1] for v in others.values() if v[1])
    imports = re.compile(rf"com\.publicissapient\.triage\.({packages})\b")
    sql = re.compile(rf"(?i)\b(?:(?:from|join|references|into|update|table|on)\s+(?:if\s+(?:not\s+)?exists\s+)?({schemas})\.\w+"
                     rf"|schema\s+(?:if\s+not\s+exists\s+)?({schemas})\b)")
    found = {"imports": [], "pom": [], "sql": []}
    for path in sorted(source.rglob("*")):
        if path.suffix not in (".java", ".sql"):
            continue
        for number, line in enumerate(read(path).splitlines(), 1):
            where = f"{path.relative_to(root).as_posix()}:{number}"
            if path.suffix == ".java" and imports.search(line):
                found["imports"].append(where)
            main = "main" in path.relative_to(source).parts
            if main and (path.suffix == ".sql" or '"' in line) and sql.search(line):
                found["sql"].append(where)
    artifacts = re.findall(r"<artifactId>([\w-]+)</artifactId>", read(root / name / "pom.xml"))
    found["pom"] = [f"{name}/pom.xml depends on {a}" for a in artifacts if a in others]
    return found


def problems(root, check):
    rows, found = [], []
    for name in SERVICES:
        if not (root / name).is_dir():
            continue
        result = check_service(root, name)
        found += [f"{name} crosses a boundary ({kind}): {hit}" for kind, hits in result.items() for hit in hits]
        rows.append([name, *["PASS" if not result[k] else f"FAIL ({len(result[k])})" for k in ("imports", "pom", "sql")]])
    content = table(["service", "no import of another service", "no pom dependency on another service",
                     "no SQL on another schema"], rows)
    return found + block(root, DOC, "boundaries", content, check)


if __name__ == "__main__":
    finish("service boundaries", problems(ROOT, "--check" in sys.argv))
