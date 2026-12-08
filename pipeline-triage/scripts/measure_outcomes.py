#!/usr/bin/env python3
"""Measured outcomes of the running Compose stack, from a seeded synthetic workload (LOCAL).

    python scripts/measure_outcomes.py --seed 42 --failures 200

Posts a fixed, seeded set of synthetic failures through the gateway: a known number of distinct faults (each a
pipeline, a task and a sample error message of a known category), repeated under new run ids so the repeats are
duplicates of the same incident, not exact re-deliveries. It then waits for the incidents to be diagnosed and writes
docs/evidence/outcomes.md and docs/evidence/outcomes.json.

Nothing is invented: when the stack is down or a token cannot be had, the script exits with an error and writes
nothing. A figure that cannot be observed is written as "not measured" with the reason.
"""
import argparse
import datetime
import json
import random
import statistics
import subprocess
import sys
import time
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import smoke_test  # noqa: E402  (the HTTP helpers and credentials are shared)

ROOT = Path(__file__).resolve().parent.parent
EVIDENCE = ROOT / "docs" / "evidence"
SETTLED = {"DIAGNOSED", "RESOLVED", "REMEDIATING"}
DUPLICATE_SHARE = 0.8  # share of the failures that repeat an earlier fault
POLL_SECONDS = 1.0
WAIT_SECONDS = 180
TOKEN_SECONDS = 120
NOTIFICATION_NOTE = ("not measured: the notification service has no read API behind the gateway, "
                     "so a delivery time cannot be observed from outside")


class StackDown(Exception):
    """The stack did not answer, or refused the credentials; nothing can be measured."""


def load_templates(data_dir=None):
    """[(orchestrator, payload, expected category)] from the sample failures, in file order."""
    directory = data_dir or smoke_test.DATA_DIR
    templates = []
    for path in sorted(directory.glob("*.json")):
        content = json.loads(path.read_text(encoding="utf-8"))
        for payload in content if isinstance(content, list) else [content]:
            category = payload.get("attributes", {}).get("expectedCategory")
            if category:
                templates.append((path.stem.split("-")[1], payload, category))
    if not templates:
        raise StackDown(f"no sample failures with an expectedCategory in {directory}")
    return templates


def build_workload(seed, failures, suffix, templates):
    """A repeatable list of failures. Same seed, count and templates give the same list (suffix aside).

    Each item: orchestrator, payload, fault (index), expected (category). Every failure after the first of a fault
    has a new runId, so the platform must de-duplicate by fingerprint, not by re-delivery.
    """
    rng = random.Random(seed)
    faults = min(failures, max(1, round(failures * (1 - DUPLICATE_SHARE))))
    chosen = [templates[rng.randrange(len(templates))] for _ in range(faults)]
    order = list(range(faults)) + [rng.randrange(faults) for _ in range(failures - faults)]
    rng.shuffle(order)
    runs = {}
    work = []
    for fault in order:
        orchestrator, base, category = chosen[fault]
        runs[fault] = runs.get(fault, 0) + 1
        payload = dict(base,
                       pipelineId=f"{base['pipelineId']}-f{fault:03d}{suffix}",
                       runId=f"{base['runId']}-r{runs[fault]:03d}{suffix}")
        work.append({"orchestrator": orchestrator, "payload": payload, "fault": fault, "expected": category})
    return work


def percentile(values, pct):
    """Nearest-rank percentile of a non-empty list."""
    ordered = sorted(values)
    rank = max(1, -(-len(ordered) * pct // 100))
    return ordered[int(rank) - 1]


def measure(client, seed, failures, suffix, templates, clock=time.monotonic, sleep=time.sleep,
            wait_seconds=WAIT_SECONDS, poll_seconds=POLL_SECONDS):
    """Runs the workload against `client` and returns the measured figures (a dict). Raises StackDown."""
    work = build_workload(seed, failures, suffix, templates)
    first_post = {}  # pipelineId -> clock reading before the first accepted post of that fault
    for item in work:
        payload = item["payload"]
        started = clock()
        status = client.post(item["orchestrator"], payload)
        if status != 202:
            raise StackDown(f"failure {payload['pipelineId']} was not accepted: HTTP {status}")
        first_post.setdefault(payload["pipelineId"], started)

    diagnosed_at = {}
    deadline = clock() + wait_seconds
    while True:
        incidents = [i for i in client.incidents() if i["pipelineId"].endswith(suffix)]
        seen = clock()
        for incident in incidents:
            if incident["status"] in SETTLED and incident["pipelineId"] not in diagnosed_at:
                diagnosed_at[incident["pipelineId"]] = seen
        if set(first_post) <= set(diagnosed_at) or seen >= deadline:
            break
        sleep(poll_seconds)

    by_pipeline = {i["pipelineId"]: i for i in incidents}
    latencies = [diagnosed_at[p] - first_post[p] for p in first_post if p in diagnosed_at]
    correct = sum(1 for item in work
                  if by_pipeline.get(item["payload"]["pipelineId"], {}).get("rootCauseCategory") == item["expected"])
    return {
        "failures_posted": len(work),
        "distinct_faults_posted": len(first_post),
        "incidents_created": len(incidents),
        "duplicate_noise_reduction_pct": round(100 * (len(work) - len(incidents)) / len(work), 1),
        "faults_diagnosed": len(diagnosed_at),
        "diagnosis_latency_seconds_p50": round(percentile(latencies, 50), 2) if latencies else None,
        "diagnosis_latency_seconds_p95": round(percentile(latencies, 95), 2) if latencies else None,
        "diagnosis_latency_seconds_mean": round(statistics.mean(latencies), 2) if latencies else None,
        "diagnosis_latency_resolution_seconds": poll_seconds,
        "categorised_correctly_pct": round(100 * correct / len(work), 1),
        "failures_categorised_correctly": correct,
        "notification_latency_seconds_p50": None,
        "notification_latency_seconds_p95": None,
        "notification_latency_note": NOTIFICATION_NOTE,
    }


class StackClient:
    """The gateway as seen from outside: a token for posting and a token for reading."""

    def __init__(self, base_url, auth_url):
        self.base_url, self.auth_url = base_url, auth_url
        self.secret = smoke_test.credential("TRIAGE_ORCHESTRATOR_SECRET")
        self.password = smoke_test.credential("TRIAGE_DEV_PASSWORD")
        if not self.secret or not self.password:
            raise StackDown("set TRIAGE_ORCHESTRATOR_SECRET and TRIAGE_DEV_PASSWORD (as for the smoke test)")
        self._renew()

    def _token(self, form):
        try:
            return smoke_test.fetch_token(self.auth_url, form)
        except smoke_test.SmokeFailure as error:
            raise StackDown(str(error)) from error

    def _renew(self):
        self.ingestor = self._token({"grant_type": "client_credentials", "client_id": "orchestrator-airflow",
                                     "client_secret": self.secret})
        self.engineer = self._token({"grant_type": "password", "client_id": "triage-ui", "username": "engineer",
                                     "password": self.password})
        self.renewed_at = time.monotonic()

    def _call(self, method, path, token_name, body=None):
        if time.monotonic() - self.renewed_at > TOKEN_SECONDS:
            self._renew()
        try:
            status, answer, _ = smoke_test.http(method, f"{self.base_url}{path}",
                                                token=getattr(self, token_name), body=body)
        except smoke_test.SmokeFailure as error:
            raise StackDown(str(error)) from error
        return status, answer

    def post(self, orchestrator, payload):
        return self._call("POST", f"/api/v1/webhooks/{orchestrator}", "ingestor", payload)[0]

    def incidents(self):
        found, page = [], 0
        while True:
            status, body = self._call("GET", f"/api/v1/incidents?size=100&page={page}", "engineer")
            if status != 200 or not isinstance(body, dict):
                raise StackDown(f"listing incidents returned HTTP {status}")
            content = body.get("content", [])
            found.extend(content)
            if len(content) < 100 or body.get("last", True):
                return found
            page += 1


def git_commit():
    try:
        head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, text=True, timeout=10)
        dirty = subprocess.run(["git", "status", "--porcelain"], cwd=ROOT, capture_output=True, text=True, timeout=10)
        return (head.stdout.strip() or "unknown") + (" (uncommitted changes present)" if dirty.stdout.strip() else "")
    except (OSError, subprocess.SubprocessError):
        return "unknown"


def fmt(value, unit=""):
    return "not measured" if value is None else f"{value}{unit}"


def render_markdown(results, meta):
    r = results
    notification = (r["notification_latency_note"] if r["notification_latency_seconds_p50"] is None else
                    f"{r['notification_latency_seconds_p50']} s p50, {r['notification_latency_seconds_p95']} s p95")
    return "\n".join([
        "# Measured outcomes (seeded synthetic workload, LOCAL)",
        "",
        f"Written by `scripts/measure_outcomes.py`; do not edit. The workload is **SYNTHETIC**: {r['failures_posted']} "
        f"failures generated from seed {meta['seed']} out of the sample failures in `test-data/failures`, posted "
        "through the gateway of the Compose stack on one developer machine. It is not production data and says "
        "nothing about a real team.",
        "",
        "| Field | Value |", "|---|---|",
        f"| Seed | {meta['seed']} |",
        f"| Date (UTC) | {meta['date']} |",
        f"| Commit | {meta['commit']} |",
        f"| Command | `{meta['command']}` |",
        "",
        "| Measure | Value |", "|---|---|",
        f"| Failures posted | {r['failures_posted']} |",
        f"| Distinct faults among them (known) | {r['distinct_faults_posted']} |",
        f"| Incidents created | {r['incidents_created']} |",
        f"| Duplicate-noise reduction (failures posted vs incidents created) | "
        f"{fmt(r['duplicate_noise_reduction_pct'], ' %')} |",
        f"| Faults diagnosed within {WAIT_SECONDS} s | {r['faults_diagnosed']} of {r['distinct_faults_posted']} |",
        f"| Ingestion to diagnosis, p50 | {fmt(r['diagnosis_latency_seconds_p50'], ' s')} |",
        f"| Ingestion to diagnosis, p95 | {fmt(r['diagnosis_latency_seconds_p95'], ' s')} |",
        f"| Failures categorised with the expected category | {r['categorised_correctly_pct']} % "
        f"({r['failures_categorised_correctly']} of {r['failures_posted']}) |",
        f"| Notification delivery latency | {notification} |",
        "",
        "How each is computed:",
        "- Duplicate-noise reduction = (failures posted - incidents created) / failures posted. Repeats of a fault "
        "use a new run id, so they are not exact re-deliveries.",
        "- Ingestion to diagnosis = time from the first accepted post of a fault to the poll that first saw its "
        f"incident DIAGNOSED or later. The poll interval ({r['diagnosis_latency_resolution_seconds']} s) is the "
        "resolution; client and stack share one machine clock.",
        "- Correct category = the incident's `rootCauseCategory` equals the `expectedCategory` of the sample, "
        "counted per failure.",
        ""])


def write_evidence(results, meta, out_dir=EVIDENCE):
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "outcomes.json").write_text(json.dumps({"meta": meta, "results": results}, indent=2) + "\n",
                                           encoding="utf-8")
    (out_dir / "outcomes.md").write_text(render_markdown(results, meta), encoding="utf-8")


def main(argv=None, client=None):
    parser = argparse.ArgumentParser(description="Measure outcomes on the running Compose stack.")
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--failures", type=int, default=200)
    parser.add_argument("--base-url", default=smoke_test.env_url("GATEWAY_URL", "http://localhost:8080"))
    parser.add_argument("--auth-url", default=smoke_test.env_url("KEYCLOAK_URL", "http://localhost:8180"))
    parser.add_argument("--out-dir", type=Path, default=EVIDENCE)
    args = parser.parse_args(argv)
    if args.failures < 1:
        print("ERROR: --failures must be at least 1", file=sys.stderr)
        return 2
    suffix = f"-m{uuid.uuid4().hex[:6]}"
    try:
        client = client or StackClient(args.base_url.rstrip("/"), args.auth_url.rstrip("/"))
        results = measure(client, args.seed, args.failures, suffix, load_templates())
    except StackDown as error:
        print(f"ERROR: cannot measure, nothing written: {error}", file=sys.stderr)
        return 2
    meta = {"seed": args.seed, "failures": args.failures,
            "date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d %H:%M"),
            "commit": git_commit(),
            "command": f"python scripts\\measure_outcomes.py --seed {args.seed} --failures {args.failures}"}
    write_evidence(results, meta, args.out_dir)
    print(json.dumps(results, indent=2))
    print(f"Wrote {args.out_dir / 'outcomes.md'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
