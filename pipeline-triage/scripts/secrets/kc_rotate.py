#!/usr/bin/env python3
"""Set a confidential client's new secret in Keycloak and prove the old one is refused. Standard library only.

Runs inside the Compose network (service `drill` in docker-compose.smoke.yml, started by scripts/rotate_drill.py),
because host port forwarding on Docker/Rancher Desktop for Windows is unreliable. The admin password and the new
client secret are read from files below /run/triage-secrets; the old secret is asked from Keycloak and stays in
memory. Prints one JSON line with step results and the caller's fingerprints; never a secret, token or password.
"""
import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

MOUNT_DIR = Path("/run/triage-secrets")
ADMIN_FILE = "KEYCLOAK_ADMIN_" "PASSWORD"
REALM = "triage"
FINGERPRINT_LENGTH = 8


class StepFailed(Exception):
    pass


def http(method, url, form=None, body=None, token=None, host=None):
    """(status, decoded JSON or None). Error bodies are not returned."""
    headers, data = {"Accept": "application/json"}, None
    if host:
        headers["Host"] = host
    if form is not None:
        data, headers["Content-Type"] = urllib.parse.urlencode(form).encode(), "application/x-www-form-urlencoded"
    if body is not None:
        data, headers["Content-Type"] = json.dumps(body).encode(), "application/json"
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            text = response.read()
            return response.status, json.loads(text) if text else None
    except urllib.error.HTTPError as error:
        return error.code, None


def rotate_client(client_id, new_secret, admin_password, request, result):
    """Appends to result["steps"]; raises StepFailed at the first step that does not hold."""
    base = (os.environ.get("KEYCLOAK_URL") or "http://keycloak:8180").rstrip("/")
    # As in scripts/smoke_test.py (verdict-14c): connect to the service name but send the public Host header, so that
    # the issuer stays the public one even if Keycloak derives it from the request.
    public = os.environ.get("KEYCLOAK_PUBLIC_URL")
    host = urllib.parse.urlsplit(public).netloc if public else None

    def call(method, path, **options):
        return request(method, base + path, host=host, **options)

    def check(name, ok, status):
        result["steps"].append({"name": name, "ok": ok, "status": status})
        if not ok:
            raise StepFailed(name)

    sign_in = {"grant_type": "password", "client_id": "admin-cli",
               "username": os.environ.get("KEYCLOAK_ADMIN_USER") or "admin"}
    sign_in.update(password=admin_password)
    status, answer = call("POST", "/realms/master/protocol/openid-connect/token", form=sign_in)
    check("Keycloak admin token obtained", status == 200, status)
    admin = answer["access_token"]

    clients = f"/admin/realms/{REALM}/clients"
    status, found = call("GET", f"{clients}?{urllib.parse.urlencode({'clientId': client_id})}", token=admin)
    confidential = status == 200 and bool(found) and not found[0].get("publicClient")
    check("Keycloak confidential client found", confidential, status)
    client = f"{clients}/{found[0]['id']}"

    status, current = call("GET", f"{client}/client-secret", token=admin)
    old_secret = (current or {}).get("value")
    # An equal value would make the "old secret is rejected" check meaningless.
    check("Keycloak current client secret read", status == 200 and bool(old_secret) and old_secret != new_secret, status)

    status = call("PUT", client, token=admin,body=dict(found[0], secret=new_secret))[0]
    result["secret_set"] = status in (200, 204)
    check("rotate the client secret through the Keycloak admin API", result["secret_set"], status)

    def token_status(secret):
        form = {"grant_type": "client_credentials", "client_id": client_id, "client_secret": secret}
        return call("POST", f"/realms/{REALM}/protocol/openid-connect/token", form=form)[0]

    status = token_status(new_secret)
    check("sign-in with the new client secret works", status == 200, status)
    status = token_status(old_secret)
    check("sign-in with the old client secret fails", status == 401, status)


def fingerprint_argument(text):
    """Anything longer than a fingerprint could be a value; it is refused so that it is never echoed."""
    if len(text) != FINGERPRINT_LENGTH or set(text) - set("0123456789abcdef"):
        raise argparse.ArgumentTypeError("not an 8-character fingerprint")
    return text


def main(argv=None, request=http, mount=MOUNT_DIR) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client_id")
    parser.add_argument("secret_file", help="name of the file below the secrets directory that holds the new secret")
    parser.add_argument("--old-fingerprint", required=True, type=fingerprint_argument)
    parser.add_argument("--new-fingerprint", required=True, type=fingerprint_argument)
    args = parser.parse_args(argv)
    result = {"ok": False, "secret_set": False, "steps": [], "error": None,
              "old_fingerprint": args.old_fingerprint, "new_fingerprint": args.new_fingerprint}
    try:
        new_secret = (Path(mount) / args.secret_file).read_text(encoding="utf-8")
        admin_password = (Path(mount) / ADMIN_FILE).read_text(encoding="utf-8")
        if not new_secret or not admin_password:
            raise StepFailed("empty secret file")
        rotate_client(args.client_id, new_secret, admin_password, request, result)
        result["ok"] = True
    except StepFailed as error:
        result["error"] = str(error)
    except Exception as error:  # only the type: a message or traceback could carry request data
        result["error"] = type(error).__name__
    print(json.dumps(result))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
