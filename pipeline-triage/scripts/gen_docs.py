#!/usr/bin/env python3
"""Generated tables: docs/SECRETS.md, docs/BFF_SESSION.md (routes), docs/DATA.md and docs/TESTING.md (coverage floor).

Run without arguments to rewrite the marked blocks, with --check to fail when one is stale.
"""
import re
import sys
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent / "secrets"))
import manifest  # noqa: E402
from doclib import ROOT, block, finish, read, table

def secrets_table(root):
    entries = manifest.load(root / "config" / "secrets.manifest.yaml")
    rows = [[f"`{e['name']}`", e["purpose"], e["owner"],
             "<br>".join(f"{service}: `{file}`" for service, file in e["consumers"].items()),
             e["source"] + (" (AWS design only)" if e.get("only") else ""), f"{e['rotation_days']} days",
             f"`{e['k8s_secret']}` / `{e['k8s_key']}`"] for e in entries]
    return table(["secret", "purpose", "owner", "consumer: file under /run/secrets", "source", "rotation",
                  "Kubernetes object / key"], rows), []


def frontend_calls(root):
    text = read(root / "frontend" / "src" / "api.ts")
    calls = []
    for name, path, method in re.findall(
            r"(\w+)\s*[:=]\s*\([^\n]*?=>\s*call(?:<[^>]*>)?\(\s*[`'](/bff/[^`']*)[`'](?:,\s*'(\w+)')?", text):
        calls.append((name, method or "GET", re.sub(r"\$\{[^}]*\}|\{[^}]*\}", "{}", path.split("?")[0])))
    return calls


def mappings(root, module):
    """(verb, path, controller file, method body) of every request mapping of a module."""
    for path in sorted((root / module / "src" / "main" / "java").rglob("*Controller.java")):
        text = read(path)
        base = re.search(r'@RequestMapping\("([^"]*)"\)', text)
        found = list(re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping(?:\((?:(?:value|path)\s*=\s*)?"([^"]*)"[^)]*\))?', text))
        for i, m in enumerate(found):
            body = text[m.end(): found[i + 1].start() if i + 1 < len(found) else len(text)]
            full = (base[1] if base else "") + (m[2] or "")
            yield m[1].upper(), re.sub(r"\{[^}]*\}", "{}", full), path.relative_to(root).as_posix(), body


def route_table(root):
    config = next(yaml.safe_load_all(read(root / "api-gateway" / "src" / "main" / "resources" / "application.yml")))
    cloud = config["spring"]["cloud"]["gateway"]
    routes = cloud.get("routes") or cloud["server"]["webflux"]["routes"]
    downstream = [(verb, path, file, route) for route in ("ingestion-service", "incident-service", "diagnosis-service",
                                                          "remediation-service")
                  for verb, path, file, _ in mappings(root, route)]
    bff = {(verb, path): (file, body) for verb, path, file, body in mappings(root, "bff")}
    for file in sorted((root / "bff" / "src" / "main" / "java").rglob("SessionController.java")):
        bff.setdefault(("GET", "/bff/session"), (file.relative_to(root).as_posix(), ""))
    service_file = next(iter(sorted((root / "bff").rglob("IncidentViewService.java"))), None)
    rows, found = [], []
    for name, method, path in frontend_calls(root):
        if path == "/bff/logout":
            rows.append([f"`{name}`", f"`{method} {path}`", "none (identity provider back channel)",
                         "none: `bff/src/main/java/com/publicissapient/triage/bff/config/BffSecurityConfig.java`", "none"])
            continue
        if (method, path) not in bff:
            found.append(f"docs/BFF_SESSION.md: frontend call {name} ({method} {path}) has no BFF mapping")
            continue
        file, body = bff[(method, path)]
        if "view(" in body and service_file:
            body += read(service_file)
        calls = re.findall(r'gateway\.(get|post)\(\s*"[\w-]+",\s*"([^"]+)"', body)
        if not calls:
            rows.append([f"`{name}`", f"`{method} {path}`<br>`{file}`", "none (answered by the BFF)", "none", "none"])
        for verb, target in calls:
            shaped = re.sub(r"\{[^}]*\}", "{}", target)
            route = next((r for r in routes for p in r["predicates"] if str(p).startswith("Path=")
                          and any(shaped.startswith(x.replace("/**", "")) for x in str(p)[5:].split(","))), None)
            end = next((d for d in downstream if d[0] == verb.upper() and d[1] == shaped), None)
            if not route or not end:
                found.append(f"docs/BFF_SESSION.md: {verb.upper()} {target} has no gateway route or service endpoint")
                continue
            rows.append([f"`{name}`", f"`{method} {path}`<br>`{file}`", f"`{route['id']}`",
                         f"`{verb.upper()} {target}`", f"{end[3]}: `{end[2]}`"])
    if len(rows) < 5:
        found.append("docs/BFF_SESSION.md: fewer than five frontend calls were found in frontend/src/api.ts")
    return table(["frontend call (`frontend/src/api.ts`)", "BFF endpoint", "gateway route", "gateway path",
                  "downstream endpoint"], rows), found


def data_tables(root):
    out, found = [], []
    for folder in sorted(root.glob("*/src/main/resources/db/migration")):
        service = folder.parents[4].name
        files = sorted(folder.glob("V*.sql"), key=lambda p: int(re.match(r"V(\d+)", p.name)[1]))
        sql = re.sub(r"--[^\n]*", "", "\n".join(read(p) for p in files))
        tables = re.findall(r"(?is)CREATE TABLE\s+(?:IF NOT EXISTS\s+)?([\w.]+)\s*\((.*?)\n\s*\)\s*;", sql)
        rows = []
        for name, body in tables:
            tenant = "tenant_id" in body or re.search(rf"(?is)ALTER TABLE\s+{re.escape(name)}\s+ADD COLUMN\s+tenant_id", sql)
            dropped = set(re.findall(r"(?i)DROP INDEX\s+(?:IF EXISTS\s+)?([\w.]+)", sql))
            indexes = [f"`{i}` ({' '.join(cols.split())})" for i, t, cols in re.findall(
                r"(?is)CREATE\s+(?:UNIQUE\s+)?INDEX\s+(?:IF NOT EXISTS\s+)?(\w+)\s+ON\s+([\w.]+)\s*(?:USING \w+\s*)?\(([^;]*?)\)\s*(?:WHERE[^;]*)?;",
                sql) if t == name]
            # an index dropped and created again by a later migration is listed once, in its latest form
            latest = {i.split("`")[1]: i for i in indexes}
            gone = [d for d in dropped if d not in latest]
            rows.append([f"`{name}`", "`tenant_id`" if tenant else "none",
                         "<br>".join(v for k, v in latest.items() if k not in gone) or "primary key only"])
        if not rows:
            found.append(f"docs/DATA.md: no table parsed for {service}")
        schema = service.replace("-service", "")
        out += [f"### {service} (schema `{schema}`)", "",
                "Migrations: " + ", ".join(f"`{p.relative_to(root).as_posix()}`" for p in files), "",
                table(["table", "tenant column", "indexes"], rows), ""]
    return "\n".join(out).rstrip(), found


def coverage_floor(root):
    lines = read(root / "pom.xml").splitlines()
    wanted = [(n, line.strip()) for n, line in enumerate(lines, 1)
              if "<coverage.minimum>" in line or "<counter>" in line]
    if not wanted:
        return "", ["docs/TESTING.md: no JaCoCo limit found in pom.xml"]
    return "\n".join([f"`pom.xml` line {n}:\n\n```xml\n{line}\n```" for n, line in wanted]), []


LOCAL_RUN = "logs/m6-live-20261130-1951.log"
# dependency -> (local proof, emulator proof, real cloud proof); None is printed as NONE
CLOUD = [("PostgreSQL", LOCAL_RUN, None, None), ("Redis", LOCAL_RUN, None, None), ("Kafka", LOCAL_RUN, None, None),
         ("Object storage (S3)", None, "logs/cloud-evidence-20261201-1637.log", None),
         ("Secrets", "logs/m5-deploy-20261127-1453.log", None, None), ("Identity (Keycloak)", LOCAL_RUN, None, None),
         ("Monitoring (Prometheus, Jaeger)", LOCAL_RUN, None, None)]


def cloud_table(root, prefix):
    found = [f"cloud table: evidence {p} does not exist" for row in CLOUD for p in row[1:] if p and not (root / p).is_file()]
    rows = [[name, *[f"[{Path(p).name}]({prefix}{p})" if p else "NONE" for p in cells]] for name, *cells in CLOUD]
    return table(["dependency", "LOCAL PROOF", "EMULATOR PROOF", "CLOUD ACCOUNT PROOF"], rows), found


def outcomes(root):
    """The outcome table of docs/01-problem-statement.md is the source; README.md shows a copy."""
    lines = read(root / "docs" / "01-problem-statement.md").split("## Value / Success Metrics", 1)[-1].split("\n## ")[0]
    rows = [line for line in lines.splitlines() if line.startswith("|")]
    return "\n".join(rows), [] if len(rows) > 2 else ["docs/01-problem-statement.md: outcome table not found"]


SUITES = [("Unit behaviour", "*/src/test/java/**/service/*Test.java", "mvn -B -ntp -q test"),
          ("Contract alignment", "scripts/gen_endpoints.py", "python scripts/gen_endpoints.py --check"),
          ("Web layer", "*/src/test/java/**/web/*ControllerTest.java", "mvn -B -ntp -q test"),
          ("Messaging flow", "*/src/test/java/**/messaging/*Test.java;*/src/test/java/**/it/*FlowIT.java;*/src/test/java/**/it/DeadLetterIT.java",
           "mvn -B -ntp -q verify"),
          ("Behaviour scenarios", "*/src/test/resources/features/*.feature", "mvn -B -ntp -q verify"),
          ("Tenancy", "*/src/test/java/**/*Tenant*Test.java;*/src/test/java/**/*Tenant*IT.java", "mvn -B -ntp -q verify"),
          ("Security", "*/src/test/java/**/*Security*Test.java;scripts/test_secret_hygiene.py",
           "mvn -B -ntp -q test ; python -m unittest discover -s scripts -p \"test_*.py\""),
          ("Local deploy smoke", "scripts/smoke_test.py", "python scripts/smoke_test.py")]


def suites(root):
    rows, found = [], []
    for name, patterns, command in SUITES:
        files = sorted({p.relative_to(root).as_posix() for x in patterns.split(";") for p in root.glob(x)})
        if not files:
            found.append(f"docs/TESTING.md: no file for the suite {name}")
        links = [f"[{Path(f).stem if f.endswith('.java') else Path(f).name}](../{f})" for f in files]
        rows.append([name, "<br>".join(links), f"`{command}`"])
    return table(["what it proves", "classes, feature files, scripts", "command"], rows), found


def estimates(root):
    """Story points per milestone, read from the backlog generator."""
    sys.path.insert(0, str(root / "backlog"))
    source = {}
    exec(compile(read(root / "backlog" / "generate_backlog.py"), "generate_backlog", "exec"),
         {"__name__": "backlog", "__file__": str(root / "backlog" / "generate_backlog.py")}, source)
    totals = {}
    for key, _, milestone, stories in source["EPICS"]:
        entry = totals.setdefault(milestone, [[], 0, 0])
        entry[0].append(key)
        entry[1] += len(stories)
        entry[2] += sum(s[2] for s in stories)
    return table(["milestone label", "epics", "stories", "points"],
                 [[m, ", ".join(e), n, p] for m, (e, n, p) in sorted(totals.items())]), []


MORE = (("README.md", "cloud", lambda r: cloud_table(r, "")), ("docs/CLOUD_NATIVE.md", "cloud", lambda r: cloud_table(r, "../")),
        ("README.md", "outcomes", outcomes), ("docs/TESTING.md", "suites", suites), ("docs/PLAN.md", "estimates", estimates))


def problems(root, check):
    found = []
    for doc, name, build in (("docs/SECRETS.md", "secrets", secrets_table), ("docs/BFF_SESSION.md", "routes", route_table),
                             ("docs/DATA.md", "data", data_tables), ("docs/TESTING.md", "coverage", coverage_floor), *MORE):
        content, errors = build(root)
        found += errors + block(root, doc, name, content, check)
    return found


if __name__ == "__main__":
    finish("generated tables", problems(ROOT, "--check" in sys.argv))
