#!/usr/bin/env python3
"""Proves the dev credentials really work against Keycloak and shows each token's roles (lesson L12).

  python scripts/check_credentials.py [--auth http://localhost:8180]      # k3s: --auth http://auth.localhost
Tries: viewer, engineer, admin (client triage-ui, password from TRIAGE_DEV_PASSWORD) and the machine client orchestrator-airflow.
Exit 0 only if every login works and has the expected role. Prints CREDENTIALS PASS or CREDENTIALS FAIL.
"""
from __future__ import annotations

import argparse
import base64
import json
import sys
import urllib.error
import urllib.parse
import urllib.request

def load_env() -> dict:
    """Values come from the process environment, falling back to the files in .run/secrets (never hard-coded)."""
    import os
    from pathlib import Path
    store = Path(__file__).resolve().parent.parent / ".run" / "secrets"
    env = {f.name: f.read_text(encoding="utf-8").strip() for f in store.glob("TRIAGE_*")}
    env.update({k: v for k, v in os.environ.items() if k.startswith("TRIAGE_")})
    return env


def cases(env: dict):
    pw, sec = env.get("TRIAGE_DEV_PASSWORD"), env.get("TRIAGE_ORCHESTRATOR_SECRET")
    if not pw or not sec:
        print("CREDENTIALS FAIL: run python scripts/secrets/triage_secrets.py init (the files the Keycloak realm import uses).")
        sys.exit(1)
    return [(u, {"grant_type": "password", "client_id": "triage-ui", "username": u, "password": pw}, r)
            for u, r in (("viewer", "VIEWER"), ("engineer", "ENGINEER"), ("admin", "ADMIN"))] + [
        ("orchestrator-airflow (machine)", {"grant_type": "client_credentials", "client_id": "orchestrator-airflow",
                                            "client_secret": sec}, "INGESTOR")]


def roles_of(token: str) -> list[str]:
    payload = token.split(".")[1]
    payload += "=" * (-len(payload) % 4)
    claims = json.loads(base64.urlsafe_b64decode(payload))
    return sorted(claims.get("realm_access", {}).get("roles", []))


def login(auth: str, realm: str, form: dict) -> tuple[bool, str, list[str]]:
    url = f"{auth.rstrip('/')}/realms/{realm}/protocol/openid-connect/token"
    req = urllib.request.Request(url, data=urllib.parse.urlencode(form).encode(), method="POST")
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            tok = json.load(r)["access_token"]
        return True, "", roles_of(tok)
    except urllib.error.HTTPError as e:
        try:
            msg = json.load(e).get("error_description", str(e))
        except Exception:  # noqa: BLE001
            msg = str(e)
        return False, f"HTTP {e.code}: {msg}", []
    except Exception as e:  # noqa: BLE001
        return False, f"cannot reach {url}: {e}", []


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--auth", default="http://localhost:8180")
    ap.add_argument("--realm", default="triage")
    a = ap.parse_args(argv)
    bad = 0
    print(f"{'login':34} {'result':6} roles")
    for name, form, want in cases(load_env()):
        ok, why, roles = login(a.auth, a.realm, form)
        good = ok and want in roles
        bad += not good
        detail = ",".join(r for r in roles if r in {"VIEWER", "ENGINEER", "ADMIN", "INGESTOR"}) if ok else why
        extra = "" if good or not ok else f"  (missing role {want})"
        print(f"{name:34} {'OK' if good else 'FAIL':6} {detail}{extra}")
    if bad:
        print("Hint: users and clients come from infra/local/keycloak/triage-realm.json; compare names and passwords there.")
    print(f"CREDENTIALS {'PASS' if not bad else 'FAIL'}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
