#!/usr/bin/env python3
"""Create the log archive bucket in the local S3 API emulator with the committed Terraform object-store module.

  python scripts/provision_object_store.py                                  # Docker Compose (localhost:4566)
  python scripts/provision_object_store.py --kube-context rancher-desktop   # k3s, through a port-forward

Does nothing when AWS_ENDPOINT_URL_S3 is set to an empty value (real AWS is applied by hand, never by this script).
The emulator accepts any key pair, so a random one is generated for each run; nothing is read from or written to .env.
"""
import argparse
import os
import secrets
import shutil
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
EXAMPLE = ROOT / "infra" / "terraform" / "aws" / "examples" / "local-emulator"
PLUGIN_CACHE = ROOT / ".work" / "tf-plugins"  # shared with scripts/evidence.ps1: one provider copy
ENDPOINT = "http://localhost:4566"


def wait_for_emulator(seconds=60):
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(ENDPOINT + "/_localstack/health", timeout=5):
                return True
        except OSError:
            time.sleep(2)
    return False


def terraform_env(environ):
    env = {k: v for k, v in environ.items() if k not in ("AWS_PROFILE", "AWS_SESSION_TOKEN", "AWS_ENDPOINT_URL_S3")}
    env["AWS_ACCESS_KEY_ID"] = "emu" + secrets.token_hex(8)
    env["AWS_SECRET_ACCESS_KEY"] = secrets.token_hex(20)
    env["TF_VAR_endpoint_url"] = ENDPOINT
    env["TF_VAR_bucket_name"] = environ.get("LOG_ARCHIVE_BUCKET") or "triage-failure-logs"
    env.setdefault("TF_PLUGIN_CACHE_DIR", str(PLUGIN_CACHE))
    Path(env["TF_PLUGIN_CACHE_DIR"]).mkdir(parents=True, exist_ok=True)
    return env


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--kube-context", help="port-forward to the emulator in the namespace triage of this context")
    a = ap.parse_args(argv)
    if os.environ.get("AWS_ENDPOINT_URL_S3") == "":
        print("AWS_ENDPOINT_URL_S3 is empty (real AWS): nothing to provision here.")
        return 0
    if not shutil.which("terraform"):
        print("terraform not found: the bucket was not created.")
        return 1
    forward = None
    if a.kube_context:
        forward = subprocess.Popen(["kubectl", "--context", a.kube_context, "-n", "triage", "port-forward",
                                    "service/s3-emulator", "4566:4566"], stdout=subprocess.DEVNULL)
    try:
        if not wait_for_emulator():
            print("The emulator does not answer on " + ENDPOINT)
            return 1
        env = terraform_env(os.environ)
        tf = ["terraform", "-chdir=" + str(EXAMPLE)]
        for command in (["init", "-input=false"], ["apply", "-auto-approve", "-input=false"]):
            code = subprocess.run(tf + command, env=env).returncode
            if code:
                return code
        return 0
    finally:
        if forward:
            forward.terminate()


if __name__ == "__main__":
    sys.exit(main())
