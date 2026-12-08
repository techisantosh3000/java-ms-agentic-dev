#!/usr/bin/env python3
"""Verifies the cross-cutting concerns of every service and writes the table of docs/CROSS_CUTTING.md (--check: verify)."""
import re
import sys

import yaml

from doclib import ROOT, block, finish, read, table

DOC = "docs/CROSS_CUTTING.md"
COMMON = "triage-common/src/main/java/com/publicissapient/triage/common"


def services(root):
    return sorted(p.parents[3].name for p in root.glob("*/src/main/resources/application.yml"))


def deep(data, dotted):
    for key in dotted.split("."):
        data = data.get(key) if isinstance(data, dict) else None
    return data


def inspect(root, name):
    """concern -> evidence text, or None when the concern is missing."""
    yml = f"{name}/src/main/resources/application.yml"
    raw = read(root / yml)
    config = next(yaml.safe_load_all(raw), {}) or {}
    java = {p.relative_to(root).as_posix(): read(p) for p in (root / name / "src" / "main" / "java").rglob("*.java")}
    # A service that scans the whole base package picks up the shared beans of triage-common.
    scans = any(re.search(r'scanBasePackages\s*=\s*"com\.publicissapient\.triage"', t) for t in java.values())
    imported = "\n".join(t for p, t in java.items() if p.endswith("Application.java"))

    def local(pattern):
        return next((p for p, t in java.items() if re.search(pattern, t)), None)

    def shared(file, simple):
        package = "com.publicissapient.triage.common." + file.split("/")[0]
        if scans or f'"{package}"' in imported or re.search(rf"\b{simple}\b", imported):
            return f"{COMMON}/{file}"
        return None

    exposure = str(deep(config, "management.endpoints.web.exposure.include") or "")
    return {
        "JSON logging": f"`{yml}` (logging.structured)" if deep(config, "logging.structured.format.console") else None,
        "ProblemDetail errors": shared("web/GlobalExceptionHandler.java", "GlobalExceptionHandler")
        or local(r"ProblemDetail\.forStatus|ErrorWebExceptionHandler"),
        "Correlation id filter": local(r"class \w*CorrelationId\w*Filter") or shared("web/CorrelationIdFilter.java", "CorrelationIdFilter"),
        "Audit log": local(r"AuditLogger\.|class GatewayAudit") or shared("security/AuditFilter.java", "AuditFilter"),
        "Health and metrics": f"`{yml}` ({exposure})" if "health" in exposure and "prometheus" in exposure else None,
        "Config from environment": f"`{yml}` ({len(re.findall(r'[$][{][A-Z]', raw))} variables)" if re.search(r"[$][{][A-Z]", raw) else None,
    }


def problems(root, check):
    rows, found, headers = [], [], None
    for name in services(root):
        result = inspect(root, name)
        headers = ["service", *result]
        found += [f"{name}: missing {concern}" for concern, evidence in result.items() if not evidence]
        rows.append([name, *[("MISSING" if not e else e if e.startswith("`") else f"`{e}`") for e in result.values()]])
    if not rows:
        return ["no service found"]
    return found + block(root, DOC, "cross-cutting", table(headers, rows), check)


if __name__ == "__main__":
    finish("cross-cutting concerns", problems(ROOT, "--check" in sys.argv))
