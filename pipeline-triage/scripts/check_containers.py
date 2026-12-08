#!/usr/bin/env python3
"""Static container hardening check (no Docker needed): Dockerfiles, docker-compose.yml and k8s/base.

Writes docs/evidence/container-hardening.md; --check fails when that file is stale or a rule FAILs.
When trivy is installed it also writes docs/evidence/trivy-{config,fs}.txt (config and filesystem scans, no image
pulls); otherwise those files say NOT RUN.
"""
import re
import shutil
import subprocess
import sys

import yaml

from doclib import ROOT, finish, read, table

REPORT = "docs/evidence/container-hardening.md"
SENSITIVE_NAME = re.compile(r"(?i)(password|passwd|secret|token|api_?key|access_key|private_key)")
# Third-party images need a writable data directory or start as root to drop privileges: recorded, not hidden.
EXCEPTION = "EXCEPTION"


def mark(ok):
    return "PASS" if ok else "FAIL"


def pinned(image):
    if "@sha256:" in image:
        return True
    last = image.rsplit("/", 1)[-1]
    return ":" in last and not last.endswith(":latest")


def dockerfile_row(root, path):
    text = re.sub(r"\\\n", " ", read(path))
    stages, images, users = set(), [], []
    for line in text.splitlines():
        words = line.split()
        if not words or words[0].startswith("#"):
            continue
        if words[0] == "FROM":
            args = [w for w in words[1:] if not w.startswith("--")]
            if args[0] not in stages:
                images.append(args[0])
            if len(args) > 2:
                stages.add(args[2])
            users = []  # USER of an earlier stage does not carry over to a new base
        elif words[0] == "USER":
            users.append(words[1])
    baked = [line for line in text.splitlines() if re.match(r"(ARG|ENV)\s", line) and SENSITIVE_NAME.search(line)]
    service = path.parent.name
    # The build context is the service folder for the frontend and the repository root for the Java images.
    ignore = path.parent / ".dockerignore" if service == "frontend" else root / ".dockerignore"
    return [f"`{path.relative_to(root).as_posix()}`",
            mark(bool(users) and re.fullmatch(r"[1-9]\d*(:\d+)?", users[-1]) is not None),
            mark(all(pinned(i) for i in images)),
            mark(re.search(r"(?m)^HEALTHCHECK\s+(?!NONE)", text) is not None),
            mark(ignore.is_file()),
            mark(not baked)]


def compose_rows(root):
    services = yaml.safe_load(read(root / "docker-compose.yml"))["services"]
    rows = []
    for name, s in services.items():
        own = "build" in s or str(s.get("image", "")).startswith("triage/")

        def hard(ok):
            return "PASS" if ok else ("FAIL" if own else EXCEPTION)

        environment = s.get("environment") or {}
        if isinstance(environment, list):
            environment = dict(e.split("=", 1) for e in environment if "=" in e)
        literal = [k for k, v in environment.items()
                   if re.search(r"(?i)(password|secret|token|secret_key)$", k) and v and "$" not in str(v)]
        rows.append([name, "built here" if own else "third party",
                     mark(pinned(str(s.get("image", "")))),
                     hard("ALL" in (s.get("cap_drop") or [])),
                     hard(s.get("read_only") is True),
                     mark(any(str(o).startswith("no-new-privileges") for o in s.get("security_opt") or [])),
                     "PASS" if "healthcheck" in s else ("PASS (image HEALTHCHECK)" if own else EXCEPTION),
                     mark(not literal)])
    return rows


def tagged_by_overlays(root):
    names = None
    for path in sorted((root / "k8s" / "overlays").glob("*/kustomization.yaml")):
        images = (yaml.safe_load(read(path)) or {}).get("images")
        if not images:
            continue
        tagged = {i["name"] for i in images if i.get("newTag", "latest") != "latest" or i.get("digest")}
        names = tagged if names is None else names & tagged
    return names or set()


def k8s_rows(root, notes):
    rows, overlay = [], tagged_by_overlays(root)
    for path in sorted((root / "k8s" / "base").glob("*.yaml")):
        for doc in yaml.safe_load_all(read(path)):
            if not doc or doc.get("kind") not in ("Deployment", "StatefulSet", "CronJob", "Job", "DaemonSet"):
                continue
            spec = doc["spec"]
            if doc["kind"] == "CronJob":
                spec = spec["jobTemplate"]["spec"]
            pod = spec["template"]["spec"]
            containers = pod.get("containers", []) + pod.get("initContainers", [])
            main = pod.get("containers", [])
            psc = pod.get("securityContext") or {}
            contexts = [c.get("securityContext") or {} for c in containers]

            def effective(c, key):
                return c.get(key, psc.get(key))

            writable = (spec["template"].get("metadata", {}).get("annotations") or {}).get("triage/writable-root-fs")
            if writable:
                notes.append(f"- `{doc['metadata']['name']}` readOnlyRootFilesystem EXCEPTION: {writable}.")
            probes = all("readinessProbe" in c or "livenessProbe" in c for c in main)
            rows.append([f"{doc['metadata']['name']} ({doc['kind']})", f"`{path.relative_to(root).as_posix()}`",
                         mark(all(effective(c, "runAsNonRoot") is True and effective(c, "runAsUser") != 0 for c in contexts)),
                         EXCEPTION if writable else mark(all(c.get("readOnlyRootFilesystem") is True for c in contexts)),
                         mark(all("ALL" in (c.get("capabilities") or {}).get("drop", []) for c in contexts)),
                         mark(all((effective(c, "seccompProfile") or {}).get("type") == "RuntimeDefault" for c in contexts)),
                         mark(all((c.get("resources") or {}).get("limits", {}).keys() >= {"memory", "cpu"} for c in containers)),
                         "n/a (batch)" if doc["kind"] in ("CronJob", "Job") else mark(probes),
                         mark(all(pinned(c["image"]) or c["image"] in overlay for c in containers)),
                         mark(not [e for c in containers for e in c.get("env", [])
                                   if re.search(r"(?i)(password|secret|token)$", e["name"]) and e.get("value")
                                   and "$(" not in e["value"]])])
    return rows


def render(root):
    files = sorted(root.glob("*/Dockerfile"))
    notes = []
    workloads = k8s_rows(root, notes)
    parts = [
        "# Container hardening (generated by `scripts/check_containers.py`, do not edit)",
        "",
        "Label: **LOCAL PROOF** for the configuration (static check of the files named below). Whether the hardened "
        "configuration has run is recorded in the generated [live-run.md](live-run.md).",
        "",
        "## Dockerfiles",
        "",
        table(["Dockerfile", "numeric non-root USER", "pinned base", "HEALTHCHECK", ".dockerignore", "no secret ARG/ENV"],
              [dockerfile_row(root, p) for p in files]),
        "",
        "## docker-compose.yml",
        "",
        table(["service", "image", "pinned", "cap_drop ALL", "read_only", "no-new-privileges", "healthcheck", "no literal secret"],
              compose_rows(root)),
        "",
        "EXCEPTION: a third-party image that writes to its own file system or changes user at start-up. Not hardened "
        "further in Compose; this is a known gap of the local Compose stack, not a PASS.",
        "",
        "## k8s/base",
        "",
        table(["workload", "manifest", "runAsNonRoot", "readOnlyRootFilesystem", "drop ALL", "seccomp RuntimeDefault",
               "cpu+memory limits", "probes", "pinned (or overlay tag)", "no literal secret"], workloads),
        "",
        *notes,
        "",
        "The seccomp and read-only root settings of `k8s/base/redis.yaml`, `k8s/base/jaeger.yaml`, "
        "`k8s/base/postgres.yaml`, `k8s/base/postgres-backup.yaml`, `k8s/base/kafka.yaml`, `k8s/base/keycloak.yaml` and "
        "`k8s/base/s3-emulator.yaml` were added after the run in that log: DESIGNED ONLY until the next local deployment.",
        "",
    ]
    return "\n".join(parts)


def trivy(root):
    out = root / "docs" / "evidence"
    for name, args in (("trivy-config.txt", ["config", "."]),
                       ("trivy-fs.txt", ["fs", "--scanners", "vuln,secret", "--skip-dirs", "**/node_modules", "."])):
        if not shutil.which("trivy"):
            text = "NOT RUN: trivy not installed\n"
        else:
            done = subprocess.run(["trivy", *args], cwd=root, capture_output=True, text=True, errors="replace")
            text = f"command: trivy {' '.join(args)}\nexit code: {done.returncode}\n\n{done.stdout[-20000:]}"
            if done.returncode:
                text += "\n" + done.stderr[-3000:]
        (out / name).write_text(text, encoding="utf-8", newline="\n")


def problems(root, check):
    text = render(root)
    found = [f"container hardening: {line}" for line in text.splitlines()
             if line.startswith("|") and "| FAIL |" in line]
    path = root / REPORT
    if check:
        if read(path) != text:
            found.append(f"{REPORT} is stale (run scripts/check_containers.py)")
        found += [f"docs/evidence/{n} is missing" for n in ("trivy-config.txt", "trivy-fs.txt")
                  if not (root / "docs" / "evidence" / n).is_file()]
    else:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8", newline="\n")
        trivy(root)
    return found


if __name__ == "__main__":
    finish("container hardening", problems(ROOT, "--check" in sys.argv))
