#!/usr/bin/env python3
"""End-to-end smoke test of a running platform, using only the Python standard library.

Posts the sample failures through the gateway, waits for them to be diagnosed, checks that a transient failure was
retried automatically and that a schema drift waits for approval, approves it, and prints a PASS/FAIL summary.

Every run appends its own suffix to pipelineId and runId, so a repeated run opens new incidents instead of being
dropped as a re-delivery.

Credentials come from the environment, else from the secret files (/run/secrets in a container, .run/secrets in
the repository): TRIAGE_ORCHESTRATOR_SECRET and TRIAGE_DEV_PASSWORD.

Base URLs come from GATEWAY_URL, KEYCLOAK_URL and BFF_URL (or the CLI options); the defaults are the localhost ports.
Inside the Compose network (docker-compose.smoke.yml) the connect address differs from the public one, so
KEYCLOAK_PUBLIC_URL and BFF_PUBLIC_URL name the public origins; both are unused when unset.
"""
import argparse
import html
import http.cookies
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

DATA_DIR = Path(__file__).resolve().parent.parent / "test-data" / "failures"
SECRET_DIRS = (Path("/run/secrets"), Path(__file__).resolve().parent.parent / ".run" / "secrets")
DIAGNOSIS_TIMEOUT_SECONDS = 120
POLL_SECONDS = 2
HTTP_TIMEOUT_SECONDS = 15
HTTP_ATTEMPTS = 6
# Answers worth repeating: rate limit, and a gateway whose upstream is not warm yet.
TRANSIENT_STATUSES = {429, 502, 503, 504}
SETTLED = {"DIAGNOSED", "RESOLVED"}


def env_url(name, default):
    """The base URL in the environment variable, else the default."""
    return os.environ.get(name) or default


def origin(url):
    parts = urllib.parse.urlsplit(url)
    return f"{parts.scheme}://{parts.netloc}"


class SmokeFailure(Exception):
    """A check that failed in a way that makes the following checks pointless."""


class Report:
    def __init__(self):
        self.results = []

    def check(self, name, passed, detail=""):
        self.results.append((name, passed))
        suffix = f" ({detail})" if detail else ""
        print(f"[{'PASS' if passed else 'FAIL'}] {name}{suffix}", flush=True)
        return passed

    def require(self, name, passed, detail=""):
        if not self.check(name, passed, detail):
            raise SmokeFailure(name)

    def summary(self):
        failed = [name for name, passed in self.results if not passed]
        print(f"\n{len(self.results) - len(failed)} passed, {len(failed)} failed")
        for name in failed:
            print(f"  failed: {name}")
        print("SMOKE TEST " + ("FAIL" if failed or not self.results else "PASS"))
        return 1 if failed or not self.results else 0


def http(method, url, token=None, body=None, form=None, host=None):
    """Returns (status, parsed JSON or text, number of attempts). Raises SmokeFailure if there is no answer."""
    headers = {"Accept": "application/json"}
    if host:
        headers["Host"] = host
    data = None
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode("utf-8")
    elif form is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        data = urllib.parse.urlencode(form).encode("ascii")
    elif method == "POST":
        data = b""

    for attempt in range(1, HTTP_ATTEMPTS + 1):
        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(request, timeout=HTTP_TIMEOUT_SECONDS) as response:
                return response.status, parse(response.read()), attempt
        except urllib.error.HTTPError as error:
            if error.code not in TRANSIENT_STATUSES or attempt == HTTP_ATTEMPTS:
                return error.code, parse(error.read()), attempt
        except OSError as error:  # URLError, refused connection, timeout
            if attempt == HTTP_ATTEMPTS:
                raise SmokeFailure(f"{method} {url}: {error}") from error
        time.sleep(min(attempt, 5))
    raise AssertionError("unreachable")


def parse(raw):
    text = raw.decode("utf-8", errors="replace")
    try:
        return json.loads(text)
    except ValueError:
        return text


def fetch_token(auth_url, form):
    url = f"{auth_url}/realms/triage/protocol/openid-connect/token"
    # The gateway and the BFF accept only the issuer OIDC_ISSUER (http://localhost:8180/realms/triage in
    # docker-compose.yml). Keycloak's KC_HOSTNAME already fixes the `iss` claim to that value; sending the public
    # Host header as well keeps the token valid if Keycloak ever derives the issuer from the request instead.
    public = os.environ.get("KEYCLOAK_PUBLIC_URL")
    host = urllib.parse.urlsplit(public).netloc if public else None
    status, answer, _ = http("POST", url, form=form, host=host)
    if status != 200 or not isinstance(answer, dict) or "access_token" not in answer:
        reason = answer.get("error_description", answer.get("error")) if isinstance(answer, dict) else None
        raise SmokeFailure(f"token request for client {form['client_id']} returned HTTP {status}: {reason}")
    return answer["access_token"]


def load_samples(run_suffix):
    """Yields (orchestrator, payload) for every sample; a file may hold one payload or an array of them."""
    files = sorted(DATA_DIR.glob("*.json"))
    if not files:
        raise SmokeFailure(f"no sample payloads in {DATA_DIR}")
    for path in files:
        orchestrator = path.stem.split("-")[1]
        content = json.loads(path.read_text(encoding="utf-8"))
        for payload in content if isinstance(content, list) else [content]:
            yield orchestrator, dict(payload,
                                     pipelineId=payload["pipelineId"] + run_suffix,
                                     runId=payload["runId"] + run_suffix)


def post_samples(report, base_url, token, run_suffix):
    """Posts the samples and returns {pipelineId: expected category}."""
    expected = {}
    seen = set()
    rejected = []
    wrong_duplicate_flags = []
    count = 0
    for orchestrator, payload in load_samples(run_suffix):
        count += 1
        pipeline = payload["pipelineId"]
        expected[pipeline] = payload.get("attributes", {}).get("expectedCategory", "")
        key = (orchestrator, payload["runId"], payload["taskId"])
        status, answer, attempts = http(
            "POST", f"{base_url}/api/v1/webhooks/{orchestrator}", token=token, body=payload)
        if status != 202:
            rejected.append(f"{pipeline}: HTTP {status}")
        # A repeated request may find that its first attempt was accepted, so its flag proves nothing.
        elif attempts == 1 and answer.get("duplicate") != (key in seen):
            wrong_duplicate_flags.append(f"{pipeline}: duplicate={answer.get('duplicate')}")
        seen.add(key)
    report.require("webhooks accepted", not rejected, "; ".join(rejected) or f"{count} posted")
    report.check("only exact re-deliveries are flagged as duplicates", not wrong_duplicate_flags,
                 "; ".join(wrong_duplicate_flags))
    return expected


def poll(probe, timeout):
    """Calls probe() until it returns (True, value) or the timeout passes; returns the last answer."""
    deadline = time.monotonic() + timeout
    while True:
        done, value = probe()
        if done or time.monotonic() >= deadline:
            return done, value
        time.sleep(POLL_SECONDS)


def incidents_of_run(base_url, token, run_suffix):
    status, page, _ = http("GET", f"{base_url}/api/v1/incidents?size=100", token=token)
    if status != 200:
        raise SmokeFailure(f"listing incidents returned HTTP {status}")
    return [incident for incident in page["content"] if incident["pipelineId"].endswith(run_suffix)]


def remediations_of(base_url, token, incident_id):
    status, actions, _ = http("GET", f"{base_url}/api/v1/remediations?incidentId={incident_id}", token=token)
    if status != 200:
        raise SmokeFailure(f"listing remediations returned HTTP {status}")
    return actions


def find_action(base_url, token, incidents, action_type, action_status):
    """Returns (incident, action) for the first incident that has such an action, otherwise None."""
    for incident in incidents:
        for action in remediations_of(base_url, token, incident["id"]):
            if action["actionType"] == action_type and action["status"] == action_status:
                return incident, action
    return None


def credential(name, secret_dirs=None):
    """The environment variable, else the secret file of that name. Never printed."""
    value = os.environ.get(name)
    for directory in secret_dirs or SECRET_DIRS:
        path = Path(directory) / name
        if not value and path.is_file():
            value = path.read_text(encoding="utf-8").strip()
    return value


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class Browser:
    """Just enough of a browser for the sign-in: cookies per host, redirects followed by the caller.

    `origins` maps a public origin to the address that reaches it from here. Redirects and form actions that name the
    public origin are sent to that address with the public Host header.
    """

    def __init__(self, origins=None):
        self.origins = origins or {}
        self.hosts = {target: urllib.parse.urlsplit(public).netloc for public, target in self.origins.items()}
        self.jars = {}
        self.opener = urllib.request.build_opener(_NoRedirect())

    def send(self, url, form=None):
        """Returns (status, headers, body text)."""
        public = origin(url)
        if public in self.origins:
            url = self.origins[public] + url[len(public):]
        public_host = self.hosts.get(origin(url))
        host = urllib.parse.urlsplit(url).netloc
        jar = self.jars.setdefault(host, {})
        data = urllib.parse.urlencode(form).encode("ascii") if form is not None else None
        request = urllib.request.Request(url, data=data)
        if public_host:
            request.add_header("Host", public_host)
        if jar:
            request.add_header("Cookie", "; ".join(f"{name}={value}" for name, value in jar.items()))
        try:
            response = self.opener.open(request, timeout=HTTP_TIMEOUT_SECONDS)
        except urllib.error.HTTPError as error:
            response = error
        except OSError as error:
            raise SmokeFailure(f"GET {url}: {error}") from error
        with response:
            for header in response.headers.get_all("Set-Cookie") or []:
                name, _, value = header.split(";", 1)[0].partition("=")
                jar[name.strip()] = value.strip()
            return response.getcode(), response.headers, response.read().decode("utf-8", errors="replace")


def check_bff(report, bff_url, username, password, browser=None):
    """The browser path: no session is refused; after the code flow the session cookie alone lists incidents."""
    browser = browser or Browser()
    listing = f"{bff_url}/bff/incidents?size=1"
    status, _, _ = browser.send(listing)
    report.check("the BFF refuses a request without a session", status == 401, f"HTTP {status}")

    status, headers, _ = browser.send(f"{bff_url}/bff/oauth2/authorization/triage-bff")
    login_url = headers.get("Location", "")
    status, _, page = browser.send(login_url) if login_url else (status, headers, "")
    form = re.search(r'<form[^>]+id="kc-form-login"[^>]*?action="([^"]+)"', page)
    if not form:
        return report.check("the BFF sign-in reaches the Keycloak login page", False, f"HTTP {status}")
    status, headers, _ = browser.send(html.unescape(form.group(1)),
                                      {"username": username, "password": password, "credentialId": ""})
    callback = headers.get("Location", "")
    if "/bff/login/oauth2/code/" not in callback:
        return report.check("Keycloak redirects back to the BFF", False, f"HTTP {status}")
    browser.send(callback)

    status, _, body = browser.send(listing)
    try:
        listed = status == 200 and isinstance(json.loads(body).get("content"), list)
    except (ValueError, AttributeError):
        listed = False
    report.check("the BFF lists incidents with the session cookie only", listed, f"HTTP {status}")
    status, _, body = browser.send(f"{bff_url}/bff/session")
    report.check("no token is exposed to the browser", status == 200 and "eyJ" not in body, f"HTTP {status}")


def public_origins(auth_url, bff_url):
    """{public origin: connect origin} for the public URLs that are set and differ from where we connect."""
    pairs = ((os.environ.get("KEYCLOAK_PUBLIC_URL"), auth_url), (os.environ.get("BFF_PUBLIC_URL"), bff_url))
    return {origin(public): origin(target) for public, target in pairs
            if public and target and origin(public) != origin(target)}


def run(report, base_url, auth_url, bff_url=None):
    secret = credential("TRIAGE_ORCHESTRATOR_SECRET")
    password = credential("TRIAGE_DEV_PASSWORD")
    if not secret or not password:
        sys.exit("Set TRIAGE_ORCHESTRATOR_SECRET and TRIAGE_DEV_PASSWORD (same values as the realm import).")
    ingestor = fetch_token(auth_url, {
        "grant_type": "client_credentials",
        "client_id": "orchestrator-airflow",
        "client_secret": secret,
    })
    report.check("INGESTOR token (client_credentials)", True)
    engineer_form = {
        "grant_type": "password",
        "client_id": "triage-ui",
        "username": "engineer",
        "password": password,
    }
    engineer = fetch_token(auth_url, engineer_form)
    report.check("ENGINEER token (password grant)", True)

    run_suffix = f"-smoke-{uuid.uuid4().hex[:8]}"
    print(f"Run suffix: {run_suffix}")
    expected = post_samples(report, base_url, ingestor, run_suffix)

    def all_settled():
        incidents = incidents_of_run(base_url, engineer, run_suffix)
        found = {incident["pipelineId"] for incident in incidents}
        waiting = sorted(set(expected) - found)
        waiting += sorted(f"{i['pipelineId']}={i['status']}" for i in incidents if i["status"] not in SETTLED)
        return not waiting, (incidents, waiting)

    done, (incidents, waiting) = poll(all_settled, DIAGNOSIS_TIMEOUT_SECONDS)
    report.check(f"incidents DIAGNOSED or RESOLVED within {DIAGNOSIS_TIMEOUT_SECONDS}s", done,
                 f"{len(incidents)} incidents" if done else "still waiting: " + ", ".join(waiting))

    def auto_retry_resolved():
        resolved = [i for i in incidents_of_run(base_url, engineer, run_suffix)
                    if expected.get(i["pipelineId"]) == "TRANSIENT_INFRA" and i["status"] == "RESOLVED"]
        match = find_action(base_url, engineer, resolved, "AUTO_RETRY", "SUCCEEDED")
        return match is not None, match

    done, match = poll(auto_retry_resolved, 60)
    report.check("a transient failure was resolved by an automatic retry", done,
                 match[0]["pipelineId"] if done else "")

    def schema_drift_pending():
        drifted = [i for i in incidents_of_run(base_url, engineer, run_suffix)
                   if expected.get(i["pipelineId"]) == "SCHEMA_DRIFT" and i["rootCauseCategory"] == "SCHEMA_DRIFT"]
        match = find_action(base_url, engineer, drifted, "MANUAL_FIX", "PENDING_APPROVAL")
        return match is not None, match

    done, match = poll(schema_drift_pending, 60)
    report.require("a schema drift is pending approval", done, match[0]["pipelineId"] if done else "")
    incident, action = match

    # Access tokens are short-lived and the waits above may have used most of one.
    engineer = fetch_token(auth_url, engineer_form)
    status, approved, _ = http("POST", f"{base_url}/api/v1/remediations/{action['id']}/approve", token=engineer)
    outcome = approved.get("status") if isinstance(approved, dict) else approved
    report.require("the engineer approves the schema drift fix", status == 200 and outcome == "SUCCEEDED",
                   f"HTTP {status}, status {outcome}")

    def incident_resolved():
        code, detail, _ = http("GET", f"{base_url}/api/v1/incidents/{incident['id']}", token=engineer)
        current = detail.get("status") if code == 200 else f"HTTP {code}"
        return current == "RESOLVED", current

    done, last_status = poll(incident_resolved, 60)
    report.check("the approved incident is RESOLVED", done, f"{incident['pipelineId']}: {last_status}")

    if bff_url:
        check_bff(report, bff_url, "engineer", password, Browser(public_origins(auth_url, bff_url)))
    else:
        print("[SKIP] BFF check: --bff-url is empty")


def main():
    parser = argparse.ArgumentParser(description="Smoke test of a running Pipeline Failure Triage Platform.")
    parser.add_argument("--base-url", default=env_url("GATEWAY_URL", "http://localhost:8080"),
                        help="API gateway (default: %(default)s)")
    parser.add_argument("--auth-url", default=env_url("KEYCLOAK_URL", "http://localhost:8180"),
                        help="Keycloak (default: %(default)s)")
    parser.add_argument("--bff-url", default=os.environ.get("BFF_URL", "http://localhost:8087"),
                        help="browser origin that serves /bff; empty skips the check (default: %(default)s)")
    args = parser.parse_args()

    report = Report()
    try:
        run(report, args.base_url.rstrip("/"), args.auth_url.rstrip("/"), args.bff_url.rstrip("/"))
    except SmokeFailure as failure:
        # A failed require() is already in the report; anything else is added here.
        if not any(name == str(failure) for name, _ in report.results):
            report.check("smoke test aborted", False, str(failure))
    except Exception as error:  # the gates parse the final line, so no error may skip the summary
        report.check("unexpected response, sample shape or error", False, f"{type(error).__name__}: {error}")
    return report.summary()


if __name__ == "__main__":
    sys.exit(main())
