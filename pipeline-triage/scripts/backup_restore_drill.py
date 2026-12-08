#!/usr/bin/env python3
"""Back up each service database, restore it into a new scratch database and compare row counts.

  python scripts/backup_restore_drill.py     # needs the running Compose stack

Everything runs inside the postgres container over its local socket: no password is read or passed. The script
creates scratch databases named drill_<db>_<timestamp> and removes only the ones it created. Writes that happen
between the dump and the count show up as a difference, so stop the traffic first.
"""
from __future__ import annotations

import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from data_evidence import DATABASES, OUT, ROOT, row_counts, run  # noqa: E402


def inside(runner, *command: str) -> str:
    return runner(["docker", "compose", "exec", "-T", "postgres", *command])


def drill_one(runner, database: str, suffix: str) -> list[tuple[str, int, int | None]]:
    scratch, dump = f"drill_{database}_{suffix}", f"/tmp/drill_{database}_{suffix}.dump"
    created = False
    try:
        inside(runner, "pg_dump", "-U", "postgres", "-Fc", "-d", database, "-f", dump)
        source = row_counts(runner, database, database)
        # createdb fails if the name exists, so nothing that was already there is ever touched.
        inside(runner, "createdb", "-U", "postgres", scratch)
        created = True
        inside(runner, "pg_restore", "-U", "postgres", "--exit-on-error", "-d", scratch, dump)
        restored = row_counts(runner, scratch, database)
        return [(table, count, restored.get(table)) for table, count in source.items()]
    finally:
        if created:
            inside(runner, "dropdb", "-U", "postgres", scratch)
        inside(runner, "rm", "-f", dump)


def drill(runner, root: Path, suffix: str) -> int:
    rows, errors = [], []
    for database in DATABASES:
        try:
            results = drill_one(runner, database, suffix)
            if not results:
                errors.append(f"{database}: no tables found in the source database")
            rows += [(database, *r) for r in results]
        except RuntimeError as error:
            errors.append(f"{database}: {error}")
    passed = not errors and all(source == restored for _, _, source, restored in rows)
    report = ["# Backup and restore drill", "", f"Run {suffix} (UTC).", "",
              f"RESULT: {'PASS' if passed else 'FAIL'}", "", "| database | table | source rows | restored rows |",
              "|---|---|---|---|",
              *[f"| {d} | {t} | {s} | {'missing' if r is None else r} |" for d, t, s, r in rows],
              *(["", "## Errors", "", *[f"- {e}" for e in errors]] if errors else []), ""]
    target = root / OUT / "backup-restore.md"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text("\n".join(report), encoding="utf-8", newline="\n")
    print(f"RESULT: {'PASS' if passed else 'FAIL'} ({target})")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(drill(run, ROOT, datetime.now(timezone.utc).strftime("%Y%m%d%H%M%S")))
