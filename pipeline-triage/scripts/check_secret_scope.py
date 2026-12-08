#!/usr/bin/env python3
"""Secrets are delivered as files, and each workload gets only its own (config/secrets.manifest.yaml).

Fails when a workload mounts a secret the manifest does not give it, when a secret appears in an environment
variable (compose, Kubernetes, env template), or when a manifest secret has no consumer. Reads names only.
"""
import re
import sys
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent / "secrets"))
import k8s_apply  # noqa: E402
import manifest  # noqa: E402

ROOT = manifest.ROOT
SECRET_NAME = re.compile(r"PASSWORD|SECRET|TOKEN|ACCESS_KEY|PRIVATE_KEY|API_KEY|WEBHOOK_URL", re.I)
COMPOSE_FILES = ("docker-compose.yml", "docker-compose.smoke.yml")
K8S_ONLY = {"postgres-backup"}  # workloads that exist in Kubernetes alone


def documents(path):
    return [d for d in yaml.safe_load_all(path.read_text(encoding="utf-8")) if d]


def env_problems(where, environment, names):
    """`environment` is {name: value}. A *_FILE variable holds a path below /run/, which is not a secret."""
    problems = []
    for name, value in environment.items():
        if re.search(r"_FILE$", name):
            if SECRET_NAME.search(name) and not str(value).startswith("/run/secrets/"):
                problems.append(f"{where}: {name} must point below /run/secrets/")
        elif name in names or SECRET_NAME.search(name):
            problems.append(f"{where}: secret in environment variable {name}")
    return problems


def check_compose(root, entries):
    by_name = {e["name"]: e for e in entries}
    names = set(by_name)
    problems, mounted = [], {}
    for file in COMPOSE_FILES:
        path = root / file
        if not path.is_file():
            continue
        data = documents(path)[0]
        for secret, spec in (data.get("secrets") or {}).items():
            if spec != {"file": f"./.run/secrets/{secret}"}:
                problems.append(f"{file}: secret {secret} must come from ./.run/secrets/{secret}")
        for service, spec in (data.get("services") or {}).items():
            environment = spec.get("environment") or {}
            if isinstance(environment, list):
                environment = dict((item.split("=", 1) + [""])[:2] for item in environment)
            problems += env_problems(f"{file}: {service}", environment, names)
            got = mounted.setdefault(service, set())
            for item in spec.get("secrets") or []:
                source, target = (item, item) if isinstance(item, str) else (item["source"], item.get("target", item["source"]))
                got.add(source)
                expected = by_name.get(source, {}).get("consumers", {}).get(service)
                if expected is None:
                    problems.append(f"{file}: {service} mounts {source}, which the manifest does not give it")
                elif expected != target:
                    problems.append(f"{file}: {service} mounts {source} as {target}, expected {expected}")
    for entry in manifest.local(entries):
        for service in entry["consumers"]:
            if service in mounted:
                if entry["name"] not in mounted[service]:
                    problems.append(f"manifest: {service} consumes {entry['name']} but does not mount it")
            elif service not in K8S_ONLY:
                problems.append(f"manifest: {entry['name']} names an unknown consumer {service}")
    return problems


def walk(node):
    if isinstance(node, dict):
        yield node
        for value in node.values():
            yield from walk(value)
    elif isinstance(node, list):
        for value in node:
            yield from walk(value)


def check_kubernetes(root, entries):
    names = {e["name"] for e in entries}
    objects = {e["k8s_secret"] for e in entries}
    problems = []
    for path in sorted((root / "k8s").rglob("*.yaml")):
        file = path.relative_to(root).as_posix()
        for document in documents(path):
            if isinstance(document, dict) and document.get("kind") == "Secret" and (document.get("data") or document.get("stringData")):
                problems.append(f"{file}: committed Secret object with data")
            workload = document.get("metadata", {}).get("name", "") if isinstance(document, dict) else ""
            for node in walk(document):
                if "secretKeyRef" in node or "secretRef" in node:
                    problems.append(f"{file}: {workload} takes a Secret object into its environment")
                env = node.get("env")
                if isinstance(env, list):
                    problems += env_problems(f"{file}: {workload}", {e["name"]: e.get("value", "") for e in env}, names)
                # A volume or projected source that reads one of the application Secret objects.
                source = node.get("secret")
                if not isinstance(source, dict):
                    continue
                obj = source.get("secretName") or source.get("name")
                if obj not in objects:
                    continue
                if not source.get("items"):
                    problems.append(f"{file}: {workload} mounts all of {obj}; list its own keys in items")
                for item in source.get("items") or []:
                    allowed = item["key"] in k8s_apply.PLAIN.get(obj, {}) or any(
                        e["k8s_secret"] == obj and e["k8s_key"] == item["key"]
                        and e["consumers"].get(workload) == item["path"] for e in entries)
                    # A patch has no workload name: the key must still be a manifest key under its file name.
                    if not workload:
                        allowed = any(e["k8s_key"] == item["key"] and item["path"] in e["consumers"].values() for e in entries)
                    if not allowed:
                        problems.append(f"{file}: {workload} mounts {obj}/{item['key']}, which the manifest does not give it")
    return problems


def check(root=ROOT, entries=None):
    entries = entries or manifest.load(root / "config" / "secrets.manifest.yaml")
    problems = [f"manifest: {e['name']} has no consumer" for e in entries if not e.get("consumers")]
    problems += check_compose(root, entries) + check_kubernetes(root, entries)
    template = root / "infra" / "local" / "env.template"
    if template.is_file():
        settings = dict(re.findall(r"(?m)^([A-Za-z_]\w*)=(.*)$", template.read_text(encoding="utf-8")))
        problems += env_problems("infra/local/env.template", settings, {e["name"] for e in entries})
    return problems


def main() -> int:
    problems = check()
    for problem in problems:
        print(problem)
    print(f"SECRET SCOPE CHECK {'FAIL' if problems else 'PASS'} ({len(problems)} findings)")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
