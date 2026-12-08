#!/usr/bin/env python3
"""Write docs/evidence/data/ from the running Compose PostgreSQL (start the stack first: scripts/up.ps1).

  python scripts/data_evidence.py

psql runs inside the container over its local socket, so no password is read or passed.
"""
from __future__ import annotations

import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = "docs/evidence/data"
DATABASES = ["incident", "diagnosis", "remediation", "notification"]
LARGE_TABLE_ROWS = 10_000
NO_ID = "00000000-0000-0000-0000-000000000000"

# name -> (database, table, origin, SQL). Hibernate adds the tenant_id predicate to each entity query (@TenantId).
HOT_QUERIES = {
    "incident-by-tenant-status": (
        "incident", "incident", "IncidentRepository.search(status, null, page)",
        "SELECT * FROM incident.incident WHERE tenant_id = 'default' AND status = 'OPEN' "
        "ORDER BY opened_at DESC LIMIT 20"),
    "diagnosis-by-incident": (
        "diagnosis", "diagnosis", "DiagnosisRepository.findByIncidentId",
        "SELECT * FROM diagnosis.diagnosis WHERE tenant_id = 'default' AND incident_id = '{id}'"),
    "remediation-by-incident": (
        "remediation", "remediation_action", "RemediationActionRepository.findByIncidentId",
        "SELECT * FROM remediation.remediation_action WHERE tenant_id = 'default' AND incident_id = '{id}'"),
    # There is no recipient column and no repository finder; the incident is the only lookup key the table has.
    "notification-by-incident": (
        "notification", "notification_delivery",
        "no repository finder; notification_delivery has no recipient column",
        "SELECT * FROM notification.notification_delivery WHERE tenant_id = 'default' AND incident_id = '{id}' "
        "ORDER BY created_at"),
}


def run(args: list[str]) -> str:
    done = subprocess.run(args, cwd=ROOT, capture_output=True, text=True, encoding="utf-8")
    if done.returncode:
        raise RuntimeError(f"{' '.join(args[:6])} failed: {done.stderr.strip()[:400]}")
    return done.stdout


def psql(runner, database: str, sql: str) -> str:
    return runner(["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", database,
                   "-v", "ON_ERROR_STOP=1", "-At", "-F", "|", "-c", sql]).strip()


def row_counts(runner, database: str, schema: str) -> dict[str, int]:
    tables = psql(runner, database, "SELECT table_name FROM information_schema.tables "
                  f"WHERE table_schema = '{schema}' AND table_type = 'BASE TABLE' ORDER BY table_name").split()
    return {t: int(psql(runner, database, f'SELECT count(*) FROM "{schema}"."{t}"')) for t in tables}


def collect(runner, root: Path) -> int:
    out = root / OUT
    out.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%MZ")
    counts = {db: row_counts(runner, db, db) for db in DATABASES}

    def write(name: str, lines: list[str]) -> None:
        (out / name).write_text("\n".join([*lines, ""]), encoding="utf-8", newline="\n")

    write("row-counts.md", ["# Table row counts", "", f"Captured {stamp}.", "", "| database | table | rows |",
                            "|---|---|---|", *[f"| {d} | {t} | {n} |" for d, ts in counts.items() for t, n in ts.items()]])
    index_lines = ["# Indexes per table", "", f"Captured {stamp}."]
    for db in DATABASES:
        rows = psql(runner, db, "SELECT tablename, indexname, indexdef FROM pg_indexes "
                    f"WHERE schemaname = '{db}' ORDER BY tablename, indexname")
        index_lines += ["", f"## {db}", "", "```", rows, "```"]
    write("indexes.md", index_lines)

    for name, (db, table, origin, sql) in HOT_QUERIES.items():
        if "{id}" in sql:
            sample = psql(runner, db, f"SELECT incident_id FROM {db}.{table} LIMIT 1")
            sql = sql.format(id=sample or NO_ID)
        plan = psql(runner, db, f"EXPLAIN (ANALYZE, BUFFERS) {sql}")
        rows = counts[db].get(table, 0)
        if "Seq Scan" not in plan:
            verdict = "no sequential scan"
        elif rows >= LARGE_TABLE_ROWS:
            verdict = "REVIEW: sequential scan on a large table; consider a new Flyway migration"
        else:
            verdict = f"sequential scan on a small table ({rows} rows); no index change justified"
        write(f"explain-{name}.md", [f"# EXPLAIN: {name}", "", f"Captured {stamp}. Source: {origin}.",
                                     f"Table rows: {rows}. Verdict: {verdict}.", "",
                                     "```sql", sql, "```", "", "```", plan, "```"])
        print(f"{name}: {verdict}")
    return 0


def main() -> int:
    try:
        return collect(run, ROOT)
    except (RuntimeError, OSError) as error:
        print(f"DATA EVIDENCE FAIL: {error}")
        return 1


if __name__ == "__main__":
    sys.exit(main())
