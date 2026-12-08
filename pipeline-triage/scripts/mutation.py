#!/usr/bin/env python3
"""Mutation testing of the diagnosis rules and the incident state machine with pitest-maven.

  python scripts/mutation.py      # needs JDK 21 and Maven; the first run downloads pitest

Targets and thresholds are in the two module POMs. Reports: evidence/quality/pit/<module>/.
"""
from __future__ import annotations

import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULES = ("diagnosis-service", "incident-service")


def command(mvn: str) -> list[str]:
    return [mvn, "-B", "-ntp", "test-compile", "org.pitest:pitest-maven:mutationCoverage",
            "-pl", ",".join(MODULES), "-am"]


def main() -> int:
    mvn = shutil.which("mvn")
    if not mvn:
        print("mutation testing needs mvn on the PATH")
        return 1
    return subprocess.run(command(mvn), cwd=ROOT).returncode


if __name__ == "__main__":
    sys.exit(main())
