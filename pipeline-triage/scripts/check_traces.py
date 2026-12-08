#!/usr/bin/env python3
"""Jaeger evidence (lessons L8, L9): one trace must contain all five services.

  python scripts/check_traces.py [--jaeger URL] [--wait 60]   (URL default: $JAEGER_URL, else localhost:16686)
Prints one line per recent trace: `<spans> spans | svc1,svc2,...`, then TRACE PASS/FAIL.
Exit 0 only if at least one trace includes every required service.
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
import urllib.request

REQUIRED = {"ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service"}


def fetch(base: str, service: str) -> list[dict]:
    url = f"{base.rstrip('/')}/api/traces?service={service}&limit=20"
    with urllib.request.urlopen(url, timeout=15) as r:
        return json.load(r)["data"]


def services_of(trace: dict) -> set[str]:
    return {p["serviceName"] for p in trace.get("processes", {}).values()}


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--jaeger", default=os.environ.get("JAEGER_URL") or "http://localhost:16686")
    ap.add_argument("--service", default="ingestion-service")
    ap.add_argument("--wait", type=int, default=60)
    a = ap.parse_args(argv)
    deadline = time.time() + a.wait
    traces: list[dict] = []
    err = ""
    best: set[str] = set()
    while True:
        try:
            traces = fetch(a.jaeger, a.service)
            err = ""
        except Exception as e:  # noqa: BLE001
            err = str(e)
        best = max((services_of(t) for t in traces), key=lambda s: len(s & REQUIRED), default=set())
        if REQUIRED <= best or time.time() >= deadline:
            break
        time.sleep(4)
    for t in traces:
        print(f"{len(t.get('spans', []))} spans | {','.join(sorted(services_of(t)))}")
    if err:
        print(f"ERROR: cannot reach Jaeger: {err}")
    missing = sorted(REQUIRED - best)
    ok = not missing
    print(f"TRACE {'PASS' if ok else 'FAIL'}: " + ("one trace spans all 5 services" if ok else "best trace is missing " + ",".join(missing)))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
