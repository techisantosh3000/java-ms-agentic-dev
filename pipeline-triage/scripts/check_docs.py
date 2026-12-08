#!/usr/bin/env python3
"""Documentation gate. Fails when
  - a relative link in README.md, SETUP.md or docs/**/*.md points nowhere,
  - a repository file named in docs/ENDPOINTS.md does not exist,
  - scripts/gen_endpoints.py would write something else than the committed docs/ENDPOINTS.md,
  - a service of the root pom, docker-compose.yml or k8s/base has no place in the C2..C5 diagrams, a diagram names a
    service or store that does not exist, or scripts/gen_c4.py would write something else than the committed files,
  - a Prometheus alert has no runbook_url that points at a heading of docs/RUNBOOKS.md or no promtool test case,
  - a Grafana dashboard does not parse, or a panel has no datasource or no query,
  - a file path cited in one of the evidence documents (CITING) does not exist,
  - a generated table is stale, a container hardening rule or a service boundary is broken, or a service misses a
    cross-cutting concern (the scripts listed in GENERATORS).
Seed and scaffold modules are left out through gen_c4.EXCLUDED_MODULES.
"""
import argparse
import json
import re
import subprocess
import sys
from pathlib import Path
from urllib.parse import unquote

import gen_c4

ROOT = Path(__file__).resolve().parent.parent
LINK = re.compile(r"\[[^\]]*\]\(\s*<?([^)<>\s]+)>?(?:\s+\"[^\"]*\")?\s*\)")
FENCE = re.compile(r"^(```|~~~).*?^\1\s*$", re.MULTILINE | re.DOTALL)
FILE = re.compile(r"`((?:[\w.-]+/)+[\w.-]+\.(?:md|ya?ml|json|py|ps1|sh|java|html|tf|csv))`")
# Stores and brokers a diagram could name by mistake; each is legal only if compose or k8s/base declares it.
FOREIGN = ("mongodb", "mysql", "mariadb", "oracle", "cassandra", "elasticsearch", "opensearch", "rabbitmq",
           "activemq", "zookeeper", "nats", "pulsar", "memcached", "dynamodb", "neo4j", "zipkin", "consul", "vault")


def documents(root):
    return [p for p in [root / "README.md", root / "SETUP.md", *sorted((root / "docs").rglob("*.md"))] if p.is_file()]


def broken_links(root):
    problems = []
    for document in documents(root):
        text = FENCE.sub("", document.read_text(encoding="utf-8-sig"))
        for target in LINK.findall(text):
            if re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*:", target) or target.startswith("#"):
                continue
            path = unquote(target.split("#", 1)[0].split("?", 1)[0])
            base = root if path.startswith("/") else document.parent
            if path and not (base / path.lstrip("/")).exists():
                problems.append(f"{document.relative_to(root).as_posix()}: broken link {target}")
    return problems


def missing_endpoint_files(root):
    listing = root / "docs" / "ENDPOINTS.md"
    if not listing.is_file():
        return ["docs/ENDPOINTS.md is missing"]
    names = sorted(set(FILE.findall(listing.read_text(encoding="utf-8-sig"))))
    return [f"docs/ENDPOINTS.md: listed file {name} is missing" for name in names if not (root / name).exists()]


def stale_endpoints(root):
    done = subprocess.run([sys.executable, str(root / "scripts" / "gen_endpoints.py"), "--check"],
                          cwd=root, capture_output=True, text=True)
    return [] if done.returncode == 0 else [
        "docs/ENDPOINTS.md differs from the output of scripts/gen_endpoints.py, or the generator did not run "
        "(it needs PyYAML): " + (done.stdout + done.stderr).strip()[-300:]]


def coverage_problems(services, shared, stores, diagrams):
    """services/shared/stores: names that exist; diagrams: file name -> text of docs/c4."""
    problems = []
    c2, c5 = diagrams.get("C2-containers.md", ""), diagrams.get("C5-deployment.md", "")
    for name in sorted(set(services) | set(stores)):
        if not re.search(rf'(\["|\[\(")({re.escape(name)})<br/>', c2):
            problems.append(f"docs/c4/C2-containers.md: {name} is missing")
        if not re.search(rf'(\["|(Deployment|StatefulSet) ){re.escape(name)}<br/>', c5):
            problems.append(f"docs/c4/C5-deployment.md: {name} is missing")
    for name in sorted(set(services) | set(shared)):
        problems += [f"docs/c4/{level}-{name}.md is missing" for level in ("C3", "C4")
                     if f"{level}-{name}.md" not in diagrams]
    known = set(services) | set(shared) | set(stores)
    for file, text in sorted(diagrams.items()):
        owner = re.match(r"C[34]-(.+)\.md$", file)
        if owner and owner[1] not in known:
            problems.append(f"docs/c4/{file}: no module or container named {owner[1]}")
        blocks = "\n".join(re.findall(r"```mermaid\n(.*?)```", text, re.S))
        named = set(re.findall(r"\b[a-z]+(?:-[a-z]+)*-service\b", blocks))
        named |= {w for w in FOREIGN if re.search(rf"\b{w}\b", blocks, re.I)}
        problems += [f"docs/c4/{file}: names {n}, which no module or manifest declares" for n in sorted(named - known)]
    return problems


def c4_problems(root):
    modules = gen_c4.modules(root)
    shared = [m for m in modules if m in gen_c4.SHARED_MODULES]
    compose = set(gen_c4.compose(root))
    workloads = {name for kind, name, _, _ in gen_c4.manifests(root) if kind in ("Deployment", "StatefulSet")}
    infrastructure = (compose | workloads) & set(gen_c4.STORES)
    services = (set(gen_c4.services(root)) | compose | workloads) - infrastructure
    diagrams = {p.name: p.read_text(encoding="utf-8-sig").replace("\r\n", "\n")
                for p in sorted((root / "docs" / "c4").glob("C*.md"))}
    problems = coverage_problems(services, shared, infrastructure, diagrams)
    problems += [f"{path} differs from the output of scripts/gen_c4.py (run it and commit the result)"
                 for path in gen_c4.stale(root, gen_c4.render(root))]
    return problems


# script -> its arguments for a read-only run
GENERATORS = {"gen_docs.py": ["--check"], "check_containers.py": ["--check"], "check_cross_cutting.py": ["--check"],
              "check_boundaries.py": ["--check"], "check_alerts.py": ["--static"]}
CITING = ("06-design-patterns.md", "ARCHITECTURE_NOTE.md", "CI_CD.md", "CLOUD_NATIVE.md", "CROSS_CUTTING.md", "DATA.md",
          "OBSERVABILITY.md", "PLAN.md", "PROVENANCE.md", "RUNBOOKS.md", "SECRETS.md", "SECRET_LEAK_RUNBOOK.md", "ACCESS_MATRIX.md", "TESTING.md",
          "adr/ADR-0010-shared-library-and-database.md")
CITED = re.compile(r"`((?:\.?[\w.-]+/)+[\w.-]+\.(?:java|ya?ml|json|py|ps1|sh|md|tf|sql|csv|log|txt|xml|conf|feature|ts))`")


def generator_problems(root):
    problems = []
    for script, args in GENERATORS.items():
        if not (root / "scripts" / script).is_file():
            continue
        done = subprocess.run([sys.executable, str(root / "scripts" / script), *args], cwd=root, capture_output=True, text=True)
        if done.returncode:
            problems.append(f"scripts/{script} {' '.join(args)}: " + (done.stdout + done.stderr).strip()[-600:])
    return problems


def cited_paths(root):
    problems = []
    for name in CITING:
        document = root / "docs" / name
        if not document.is_file():
            continue
        for path in sorted(set(CITED.findall(FENCE.sub("", document.read_text(encoding="utf-8-sig"))))):
            if not (root / path).exists() and not (document.parent / path).exists():
                problems.append(f"docs/{name}: cited path {path} does not exist")
    return problems


def dashboard_problems(root):
    problems = []
    for path in sorted((root / "infra").rglob("dashboards/*.json")):
        where = path.relative_to(root).as_posix()
        try:
            panels = list(json.loads(path.read_text(encoding="utf-8-sig")).get("panels", []))
        except ValueError as error:
            problems.append(f"{where}: does not parse: {error}")
            continue
        if not panels:
            problems.append(f"{where}: no panels")
        while panels:
            panel = panels.pop(0)
            if panel.get("type") == "row":
                panels += panel.get("panels", [])
                continue
            if panel.get("type") == "text":
                continue
            targets = panel.get("targets") or []
            title = panel.get("title", "?")
            if not panel.get("datasource") and not (targets and all(x.get("datasource") for x in targets)):
                problems.append(f"{where}: panel '{title}' has no datasource")
            if not targets or not all(str(x.get("expr") or x.get("query") or "").strip() for x in targets):
                problems.append(f"{where}: panel '{title}' has an empty query")
    return problems


def anchor(heading):
    return re.sub(r"\s", "-", re.sub(r"[^\w\s-]", "", heading.strip().lower()))


def runbook_problems(root):
    anchors = {anchor(h) for h in re.findall(r"^#+\s+(.*)$", gen_c4.read(root / "docs" / "RUNBOOKS.md"), re.M)}
    problems = []
    for path in sorted((root / "infra").rglob("*")):
        if path.suffix not in (".yml", ".yaml", ".tpl", ".tf") or ".terraform" in path.parts:
            continue
        for block in re.split(r"(?m)^(?=[ \t]*- alert:)", gen_c4.read(path))[1:]:
            name = re.search(r"- alert:\s*(\S+)", block)[1]
            url = re.search(r"runbook_url:\s*[\"']?([^\"'\s]+)", block)
            where = path.relative_to(root).as_posix()
            if not url:
                problems.append(f"{where}: alert {name} has no runbook_url")
            elif "docs/RUNBOOKS.md#" not in url[1] or url[1].split("#", 1)[1] not in anchors:
                problems.append(f"{where}: alert {name} points at a missing runbook anchor: {url[1]}")
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=str(ROOT))
    root = Path(parser.parse_args(argv).root).resolve()
    problems = broken_links(root) + missing_endpoint_files(root)
    if (root / "scripts" / "gen_endpoints.py").is_file():
        problems += stale_endpoints(root)
    if (root / "pom.xml").is_file():
        problems += c4_problems(root) + runbook_problems(root)
    problems += dashboard_problems(root) + cited_paths(root) + generator_problems(root)
    for problem in problems:
        print("FAIL " + problem)
    print(f"{'FAIL' if problems else 'PASS'}: documentation check, {len(problems)} problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
