#!/usr/bin/env python3
"""Prometheus evidence (lessons L7): every scrape target must be up. Retries while services finish starting.

  python scripts/check_targets.py [--prom http://localhost:9090] [--expect 6] [--wait 90]
Exit 0 only if at least --expect targets exist and all are up.
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.request


def fetch(base: str) -> list[dict]:
    with urllib.request.urlopen(base.rstrip("/") + "/api/v1/targets", timeout=10) as r:
        return json.load(r)["data"]["activeTargets"]


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--prom", default="http://localhost:9090")
    ap.add_argument("--expect", type=int, default=6)
    ap.add_argument("--wait", type=int, default=90)
    a = ap.parse_args(argv)
    deadline = time.time() + a.wait
    targets: list[dict] = []
    err = ""
    while True:
        try:
            targets = fetch(a.prom)
            err = ""
        except Exception as e:  # noqa: BLE001 - report and retry
            err = str(e)
        if targets and len(targets) >= a.expect and all(t["health"] == "up" for t in targets):
            break
        if time.time() >= deadline:
            break
        time.sleep(3)
    print("scrapePool           health  lastError")
    for t in sorted(targets, key=lambda x: x["scrapePool"]):
        print(f"{t['scrapePool']:20} {t['health']:7} {t.get('lastError', '')}")
    if err:
        print(f"ERROR: cannot reach Prometheus: {err}")
    up = sum(t["health"] == "up" for t in targets)
    ok = bool(targets) and len(targets) >= a.expect and up == len(targets)
    print(f"TARGETS {'PASS' if ok else 'FAIL'}: {up}/{len(targets)} up (expected at least {a.expect})")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
