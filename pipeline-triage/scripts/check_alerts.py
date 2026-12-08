#!/usr/bin/env python3
"""promtool check rules / test rules with the Prometheus image that docker-compose.yml already uses (never pulled here).

Prints ALERTS PASS or ALERTS FAIL, or ALERTS SKIPPED with the reason when Docker or the image is unavailable.
--static (used by check_docs.py, no Docker) only verifies that every alert has a unit-test case.
"""
import re
import shutil
import subprocess
import sys

from doclib import ROOT, read

BASE = "infra/observability/prometheus"


def uncovered(root):
    rules = "".join(read(p) for p in sorted((root / BASE / "rules").glob("*.yml")))
    tests = read(root / BASE / "tests" / "alerts_test.yml")
    tested = set(re.findall(r"(?m)^\s*alertname:\s*(\S+)", tests))
    return [f"{BASE}/tests/alerts_test.yml: alert {n} has no test case"
            for n in re.findall(r"- alert:\s*(\S+)", rules) if n not in tested]


def main(argv):
    missing = uncovered(ROOT)
    for problem in missing:
        print("FAIL " + problem)
    if "--static" in argv or missing:
        print("ALERTS FAIL" if missing else "ALERTS PASS (static: every alert has a test case; promtool not run)")
        return 1 if missing else 0
    image = re.search(r"image:\s*(prom/prometheus:\S+)", read(ROOT / "docker-compose.yml"))[1]
    if not shutil.which("docker") or subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode:
        print(f"ALERTS SKIPPED: Docker is unavailable or the image {image} is not present locally")
        return 0
    mount = f"{(ROOT / BASE).resolve()}:/p:ro"
    for command in (["check", "rules", "/p/rules/triage-alerts.yml"], ["test", "rules", "/p/tests/alerts_test.yml"]):
        done = subprocess.run(["docker", "run", "--rm", "--pull", "never", "--entrypoint", "promtool", "-v", mount, image, *command])
        if done.returncode:
            print("ALERTS FAIL")
            return 1
    print("ALERTS PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
