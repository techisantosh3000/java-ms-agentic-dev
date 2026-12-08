#!/usr/bin/env python3
"""Rotation drill against the running Compose stack, with evidence (docs/SECRET_LEAK_RUNBOOK.md).

Rotates the incident database role password and the orchestrator-airflow client secret, proves the old values are
refused and the new ones accepted, runs the smoke test and writes docs/evidence/secrets/rotation-<date>.md.
The report holds salted fingerprints, step results and timings; never a value. Exit code 0 only on PASS.

Every Keycloak call is made by scripts/secrets/kc_rotate.py inside the Compose network. A run that fails after the
database steps passed records that in .run/drill-state.json (fingerprints and timings, no values); the next run does
not repeat them. A passing run removes the file.
"""
import argparse
import json
import secrets
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent / "secrets"))
import triage_secrets as ts  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
REPORT_DIR = ROOT / "docs" / "evidence" / "secrets"
# Manifest names of the items the drill touches.
DB_ITEM, CLIENT_ITEM = "INCIDENT_DB_" "PASSWORD", "TRIAGE_ORCHESTRATOR_" "SECRET"
CLIENT = "orchestrator-airflow"
NETWORK_NOTE = ("Keycloak calls ran inside the Compose network because host port forwarding on Docker/Rancher Desktop "
                "for Windows is unreliable.")

# The new value is read from the mounted file inside the container: it is on no command line.
ALTER_ROLE_SQL = "\\set pw `cat /run/secrets/INCIDENT_DB_PASSWORD`\nALTER ROLE incident PASSWORD :'pw';\n"
ALTER_ROLE = ["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", "postgres",
              "-v", "ON_ERROR_STOP=1", "-q"]
# The password under test arrives on standard input. "-h postgres" forces password authentication (not trust).
LOGIN = ["docker", "compose", "exec", "-T", "postgres", "sh", "-c",
         'IFS= read -r PGPASSWORD; export PGPASSWORD; exec psql -w -h postgres -U incident -d incident -tAc "select 1"']
RESTART = ["docker", "compose", "restart", "incident-service"]
WAIT = ["docker", "compose", "up", "-d", "--no-deps", "--wait", "--wait-timeout", "300", "incident-service"]
COMPOSE_RUN = ["docker", "compose", "-f", "docker-compose.yml", "-f", "docker-compose.smoke.yml", "run", "--rm", "-T"]
SMOKE_IN_NETWORK = COMPOSE_RUN + ["smoke", "python", "scripts/smoke_test.py", "--bff-url", "http://frontend:8087"]
# Followed by: client id, secret file name and the two fingerprints. --no-deps: the drill starts no other container.
KC_ROTATE = COMPOSE_RUN + ["--no-deps", "drill", "python", "scripts/secrets/kc_rotate.py"]


def run_command(command, stdin=None) -> int:
    """The exit code. Output is captured and dropped, so that nothing sensitive reaches a console or a log."""
    return subprocess.run(command, cwd=ROOT, input=stdin.encode() if stdin else None, capture_output=True,
                          timeout=900).returncode


def capture_command(command):
    """(exit code, standard output). Only for kc_rotate.py, which prints no value; standard error is dropped."""
    done = subprocess.run(command, cwd=ROOT, capture_output=True, timeout=900)
    return done.returncode, done.stdout.decode("utf-8", errors="replace")


def last_json(text):
    for line in reversed(text.splitlines()):
        if line.startswith("{"):
            try:
                return json.loads(line)
            except ValueError:
                return None
    return None


class DrillFailure(Exception):
    pass


class Drill:
    def __init__(self, store=ts.STORE, run=run_command, capture=capture_command):
        self.store, self.run, self.capture = Path(store), run, capture
        self.state = self.store.parent / "drill-state.json"
        self.salt = secrets.token_bytes(16)
        self.steps, self.fingerprints = [], {}
        self.errors, self.notes, self.smoke_result = [], [], "not run"

    def read(self, name):
        return (self.store / name).read_text(encoding="utf-8")

    def step(self, title, action):
        started = time.monotonic()
        try:
            ok = bool(action())
        except (DrillFailure, OSError, subprocess.SubprocessError, KeyError, IndexError, TypeError) as error:
            ok = False
            title += f" ({type(error).__name__})"
        self.steps.append((title, ok, time.monotonic() - started))
        if not ok:
            raise DrillFailure(title)

    def rotate(self, name):
        old = self.read(name)
        [(_, before, after)] = ts.rotate([name], self.store, salt=self.salt)
        self.fingerprints[name] = (before, after)
        return old

    def database(self):
        old = {}

        def change():
            old["value"] = self.rotate(DB_ITEM)
            if self.run(ALTER_ROLE, ALTER_ROLE_SQL) != 0:
                ts.write(self.store / DB_ITEM, old["value"])  # the database still has the old one
                return False
            return True

        self.step("write a new incident password and ALTER ROLE", change)
        self.step("restart incident-service and wait until healthy",
                  lambda: self.run(RESTART) == 0 and self.run(WAIT) == 0)
        self.step("the new database password is accepted",
                  lambda: self.run(LOGIN, self.read(DB_ITEM) + "\n") == 0)
        self.step("the old database password is rejected", lambda: self.run(LOGIN, old["value"] + "\n") != 0)

    def recorded_database(self):
        """The database record of an earlier, unfinished run, or None."""
        try:
            record = json.loads(self.state.read_text(encoding="utf-8"))["database"]
            return record if {"at", "old", "new", "steps"} <= set(record) else None
        except (OSError, ValueError, KeyError, TypeError):
            return None

    def database_once(self):
        record = self.recorded_database()
        if record:
            self.fingerprints[DB_ITEM] = (record["old"], record["new"])
            self.steps += [(title, True, seconds) for title, seconds in record["steps"]]
            self.notes.append(f"The database steps and the `{DB_ITEM}` fingerprints are carried over from the run at "
                              f"{record['at']} (its own salt); they were not repeated.")
            return
        first = len(self.steps)
        self.database()
        old, new = self.fingerprints[DB_ITEM]
        record = {"at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "old": old, "new": new,
                  "steps": [[title, seconds] for title, _, seconds in self.steps[first:]]}
        self.state.write_text(json.dumps({"database": record}), encoding="utf-8")

    def client(self):
        """Writes the new value to the secrets file, then kc_rotate.py in the network applies and checks it."""
        old_value = self.read(CLIENT_ITEM)
        started = time.monotonic()
        self.rotate(CLIENT_ITEM)
        old, new = self.fingerprints[CLIENT_ITEM]
        command = KC_ROTATE + [CLIENT, CLIENT_ITEM, "--old-fingerprint", old, "--new-fingerprint", new]
        try:
            code, output = self.capture(command)
            result = last_json(output)
        except (OSError, subprocess.SubprocessError) as error:
            code, result = type(error).__name__, None
        seconds = time.monotonic() - started
        if not (result and result.get("secret_set")):
            ts.write(self.store / CLIENT_ITEM, old_value)  # Keycloak did not confirm the new one
            self.fingerprints[CLIENT_ITEM] = (old, old)
        if result is None:
            self.errors.append(f"Keycloak runner gave no result ({code}). Command: {' '.join(command)}")
            self.steps.append(("run kc_rotate.py in the Compose network", False, seconds))
            raise DrillFailure("runner")
        # One container run: its duration is shown on the first row.
        for index, item in enumerate(result.get("steps", [])):
            self.steps.append((item["name"], item["ok"] is True, 0.0 if index else seconds))
        if code != 0 or result.get("ok") is not True:
            self.errors.append(f"kc_rotate.py failed: {result.get('error')} (exit {code})")
            if all(ok for _, ok, _ in self.steps):
                self.steps.append(("run kc_rotate.py in the Compose network", False, seconds))
            raise DrillFailure("keycloak")

    def smoke(self):
        self.smoke_result = "FAIL"
        self.step("smoke test", lambda: self.run(SMOKE_IN_NETWORK) == 0)
        self.smoke_result = "PASS"

    def execute(self) -> bool:
        try:
            def record():
                for name in (DB_ITEM, CLIENT_ITEM):
                    value = ts.fingerprint(self.read(name), self.salt)
                    self.fingerprints[name] = (value, value)
                return True

            self.step("record the current fingerprints", record)
            self.database_once()
            self.client()
            self.smoke()
        except DrillFailure:
            return False
        self.state.unlink(missing_ok=True)  # the next drill rotates everything again
        return True

    def report(self, passed, when) -> str:
        lines = [f"# Secret rotation drill {when:%Y-%m-%d %H:%M} UTC", "",
                 "LOCAL (Docker Compose on the developer machine). Written by `scripts/rotate_drill.py`.",
                 "Fingerprints are 8 characters of sha256(value + a random salt used for this run only).", "",
                 "| Secret | Old fingerprint | New fingerprint |", "|---|---|---|"]
        lines += [f"| `{name}` | {old} | {new if new != old else 'not rotated'} |"
                  for name, (old, new) in self.fingerprints.items()]
        lines += ["", "| Step | Result | Seconds |", "|---|---|---|"]
        lines += [f"| {title} | {'ok' if ok else 'FAILED'} | {seconds:.1f} |" for title, ok, seconds in self.steps]
        lines += ["", f"Smoke test: {self.smoke_result}", "", NETWORK_NOTE]
        lines += [line for note in self.notes + self.errors for line in ("", note)]
        lines += ["", f"RESULT: {'PASS' if passed else 'FAIL'}", ""]
        return "\n".join(lines)


def main(argv=None, drill=None, report_dir=REPORT_DIR) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.parse_args(argv)
    drill = drill or Drill()
    passed = drill.execute()
    when = datetime.now(timezone.utc)
    report_dir.mkdir(parents=True, exist_ok=True)
    path = report_dir / f"rotation-{when:%Y-%m-%d}.md"
    path.write_text(drill.report(passed, when), encoding="utf-8")
    for error in drill.errors:
        print(error, file=sys.stderr)
    print(f"RESULT: {'PASS' if passed else 'FAIL'} ({path})")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
