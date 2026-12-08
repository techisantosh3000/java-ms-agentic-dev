#!/usr/bin/env python3
"""Create or update the Kubernetes Secret objects from .run/secrets at deploy time.

The objects are sent to kubectl on standard input: no value reaches a command line, a file or the output.
Use this instead of the Terraform secrets module, not together with it (both would own the same objects).
"""
import argparse
import base64
import json
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import manifest  # noqa: E402
import triage_secrets  # noqa: E402

# Not secret, but the pods read them from the same objects.
PLAIN = {"triage-keycloak": {"KC_BOOTSTRAP_ADMIN_USERNAME": "admin"}, "triage-app": {"GRAFANA_ADMIN_USER": "admin"}}


def build(namespace, store, entries):
    objects = {}
    for entry in entries:
        objects.setdefault(entry["k8s_secret"], {})[entry["k8s_key"]] = (store / entry["name"]).read_bytes()
    for name, values in PLAIN.items():
        for key, value in values.items():
            objects.setdefault(name, {})[key] = value.encode()
    items = [{"apiVersion": "v1", "kind": "Secret", "type": "Opaque",
              "metadata": {"name": name, "namespace": namespace},
              "data": {key: base64.b64encode(value).decode() for key, value in data.items()}}
             for name, data in sorted(objects.items())]
    return {"apiVersion": "v1", "kind": "List", "items": items}


def main(argv=None, store=triage_secrets.STORE, run=subprocess.run) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--context", default="rancher-desktop")
    parser.add_argument("--namespace", default="triage")
    args = parser.parse_args(argv)
    entries = manifest.local(manifest.load())
    problems = triage_secrets.verify(store, entries)
    if problems:
        print("run triage_secrets.py init first: " + "; ".join(problems), file=sys.stderr)
        return 1
    payload = build(args.namespace, store, entries)
    # Server-side apply: no copy of the data is kept in a last-applied annotation.
    result = run(["kubectl", "--context", args.context, "apply", "--server-side", "--force-conflicts", "-f", "-"],
                 input=json.dumps(payload).encode(), capture_output=True)
    if result.returncode:
        print("kubectl apply failed (output withheld: it can quote the objects)", file=sys.stderr)
        return 1
    print("applied: " + ", ".join(item["metadata"]["name"] for item in payload["items"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
