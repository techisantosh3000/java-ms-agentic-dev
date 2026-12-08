#!/usr/bin/env python3
"""Fail early if any container image tag is missing, short or 'latest' (lesson L1).

Scans docker-compose.yml, k8s/, infra/ for `image:` lines (and terraform `image = "..."`) and the
`FROM` lines of */Dockerfile, then runs `docker manifest inspect <image>` for each external image.
Locally built images (triage/<svc>:local) and templated ones (${...}) are skipped.

  python scripts/check_images.py            # online check against the registry
  python scripts/check_images.py --offline  # format check only (no network)
Env DOCKER overrides the docker binary (used by tests).
"""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCAN = ["docker-compose.yml", "docker-compose.smoke.yml", "k8s", "infra"]
EXT = {".yml", ".yaml", ".tf"}
LINE = re.compile(r"""^\s*-?\s*image\s*[:=]\s*["']?([^\s"'#]+)["']?\s*$""")
FROM = re.compile(r"^\s*FROM\s+(?:--\S+\s+)*(\S+)(?:\s+AS\s+(\S+))?\s*$", re.IGNORECASE)
SKIP_PREFIX = ("triage/", "ghcr.io/OWNER")


def find_images(root: Path = ROOT) -> dict[str, list[str]]:
    found: dict[str, list[str]] = {}
    files: list[Path] = []
    for item in SCAN:
        p = root / item
        if p.is_file():
            files.append(p)
        elif p.is_dir():
            files += [f for f in p.rglob("*") if f.suffix in EXT and f.is_file()]
    for f in files:
        for n, line in enumerate(f.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
            m = LINE.match(line)
            if m:
                found.setdefault(m.group(1), []).append(f"{f.relative_to(root).as_posix()}:{n}")
    # Base images of the Dockerfiles (<module>/Dockerfile); a FROM that names an earlier stage is not an image.
    for f in sorted(root.glob("*/Dockerfile")):
        stages: set[str] = set()
        for n, line in enumerate(f.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
            m = FROM.match(line)
            if m:
                if m.group(1) not in stages and m.group(1) != "scratch":
                    found.setdefault(m.group(1), []).append(f"{f.relative_to(root).as_posix()}:{n}")
                if m.group(2):
                    stages.add(m.group(2))
    return found


def is_external(image: str) -> bool:
    return not ("${" in image or image.startswith(SKIP_PREFIX) or image.endswith(":local"))


def format_problem(image: str) -> str | None:
    if not is_external(image):
        return None
    last = image.rsplit("/", 1)[-1]
    if ":" not in last and "@" not in image:
        return "no tag (defaults to latest)"
    tag = last.split(":", 1)[1] if ":" in last else ""
    if tag in ("latest", ""):
        return "tag 'latest' is not allowed"
    return None


def exists(image: str, docker: str) -> tuple[bool, str]:
    try:
        r = subprocess.run([docker, "manifest", "inspect", image], capture_output=True, text=True, timeout=90)
    except (OSError, subprocess.TimeoutExpired) as e:
        return False, f"could not run docker: {e}"
    if r.returncode == 0:
        return True, ""
    output = (r.stderr or r.stdout).strip()
    # A rate limit says nothing about the tag. A local copy under the same tag shows that it exists (lesson L27).
    if "toomanyrequests" in output and is_local(image, docker):
        return True, ""
    return False, output.splitlines()[-1][:160] if output else "not found"


def is_local(image: str, docker: str) -> bool:
    try:
        r = subprocess.run([docker, "image", "inspect", image], capture_output=True, text=True, timeout=30)
    except (OSError, subprocess.TimeoutExpired):
        return False
    return r.returncode == 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--offline", action="store_true")
    ap.add_argument("--root", default=str(ROOT))
    a = ap.parse_args(argv)
    images = find_images(Path(a.root))
    if not images:
        # A wrong root or a broken pattern must not look like success.
        print(f"FAIL no images found to check under {a.root}")
        return 1
    docker =os.environ.get("DOCKER", "docker")
    bad = 0
    for image, where in sorted(images.items()):
        problem = format_problem(image)
        if problem is None and not a.offline and is_external(image):
            ok, why = exists(image, docker)
            problem = None if ok else f"not found in registry ({why})"
        status = "OK  " if problem is None else "FAIL"
        bad += problem is not None
        print(f"{status} {image:55} {problem or ''}  [{where[0]}]")
    print(f"{len(images)} images checked, {bad} problem(s)")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
