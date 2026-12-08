"""Tests for the self-healing tooling: kit_check, check_credentials, allowed tools, ASCII-only PowerShell, heal task.
Run: python -m unittest discover -s codegen/tests -v"""
import base64
import os
import json
import re
import subprocess
import sys
import tempfile
import threading
import unittest
import uuid
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
sys.path.insert(0, str(ROOT / "codegen"))

import check_credentials  # noqa: E402
import claude_runner  # noqa: E402
import kit_check  # noqa: E402


def jwt(roles):
    def b(d):
        return base64.urlsafe_b64encode(json.dumps(d).encode()).rstrip(b"=").decode()
    return f"{b({'alg': 'none'})}.{b({'realm_access': {'roles': roles}})}.sig"


# Values the fake identity provider accepts; new on every run.
LOGIN_ENV = {name: uuid.uuid4().hex for name in ("TRIAGE_DEV_PASSWORD", "TRIAGE_ORCHESTRATOR_SECRET")}
USER_VALUE, CLIENT_VALUE = LOGIN_ENV.values()


class FakeKeycloak(BaseHTTPRequestHandler):
    good = {("viewer", USER_VALUE): ["VIEWER"], ("engineer", USER_VALUE): ["ENGINEER", "VIEWER"], ("admin", USER_VALUE): ["ADMIN", "ENGINEER", "VIEWER"]}

    def do_POST(self):  # noqa: N802
        form = dict(p.split("=", 1) for p in self.rfile.read(int(self.headers["Content-Length"])).decode().split("&"))
        roles = None
        if form["grant_type"] == "password":
            roles = self.good.get((form["username"], form["password"]))
        elif form.get("client_secret") == CLIENT_VALUE:
            roles = ["INGESTOR"]
        if roles is None:
            self.send_response(401)
            self.end_headers()
            self.wfile.write(json.dumps({"error": "invalid_grant", "error_description": "Invalid user credentials"}).encode())
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps({"access_token": jwt(roles)}).encode())

    def log_message(self, *a):
        pass


class CredentialsTest(unittest.TestCase):
    def setUp(self):
        os.environ.update(LOGIN_ENV)

    def tearDown(self):
        os.environ.pop("TRIAGE_DEV_PASSWORD", None)
        os.environ.pop("TRIAGE_ORCHESTRATOR_SECRET", None)

    def run_with(self, handler):
        srv = HTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        try:
            return check_credentials.main(["--auth", f"http://127.0.0.1:{srv.server_port}"])
        finally:
            srv.shutdown()
            srv.server_close()

    def test_passes_when_all_four_logins_work_with_expected_roles(self):
        self.assertEqual(self.run_with(FakeKeycloak), 0)

    def test_fails_when_a_password_is_wrong(self):
        handler = type("H", (FakeKeycloak,), {"good": {("viewer", "t-pw"): ["VIEWER"]}})
        self.assertEqual(self.run_with(handler), 1)

    def test_fails_when_keycloak_is_unreachable(self):
        self.assertEqual(check_credentials.main(["--auth", "http://127.0.0.1:1"]), 1)

    def test_documented_credentials_match_the_realm_spec_in_prompt_17(self):
        p17 = next((ROOT / "codegen/prompts").glob("17-*.md")).read_text(encoding="utf-8")
        for needle in ("orchestrator-airflow", "triage-ui"):
            self.assertIn(needle, p17)


class KitCheckTest(unittest.TestCase):
    def with_root(self, root):
        old = kit_check.ROOT
        kit_check.ROOT = root
        return old

    def test_repo_itself_is_healthy(self):
        self.assertEqual(kit_check.check(False), [])

    def test_reports_missing_and_stale_files_with_the_fix(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "CLAUDE.md").write_text("old content", encoding="utf-8")
            old = self.with_root(root)
            try:
                problems = kit_check.check(False)
            finally:
                kit_check.ROOT = old
            self.assertTrue(any(p.startswith("STALE") and "CLAUDE.md" in p and "Expand-Archive -Force" in p for p in problems))
            self.assertTrue(any(p.startswith("MISSING") and "scripts/heal.ps1" in p for p in problems))

    def test_fix_strips_bom_from_json_and_repairs_mojibake(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / ".claude").mkdir()
            (root / ".claude/settings.json").write_bytes(b"\xef\xbb\xbf" + b'{"a": 1}')
            good = "Pipeline \u2014 instructions \u2192 done"
            # UTF-8 bytes decoded as cp1252 is the typical mojibake; the repair must restore the original text
            moji = good.encode("utf-8").decode("cp1252", errors="ignore")
            self.assertNotEqual(moji, good)
            (root / "note.md").write_text(moji, encoding="utf-8")
            old = self.with_root(root)
            try:
                before = kit_check.check(False)
                kit_check.check(True)
                json.loads((root / ".claude/settings.json").read_text(encoding="utf-8"))  # parses without BOM
                self.assertFalse((root / ".claude/settings.json").read_bytes().startswith(b"\xef\xbb\xbf"))
            finally:
                kit_check.ROOT = old
            self.assertTrue(any(p.startswith("BOM") for p in before))
            self.assertTrue(any(p.startswith("MOJIBAKE") for p in before))
            self.assertEqual((root / "note.md").read_text(encoding="utf-8"), good)


class AllowedToolsAndScriptsTest(unittest.TestCase):
    def test_runner_allows_the_read_only_commands_gates_need_and_nothing_destructive(self):
        tools = claude_runner.ALLOWED_TOOLS
        for needed in ("Bash(docker manifest *)", "Bash(kubectl -n triage *)", "Bash(powershell -File scripts/*)", "Bash(python *)"):
            self.assertIn(needed, tools)
        for bad in ("kubectl delete", "git push", "prune", "Bash(rm", "Bash(del", "Bash(Remove-Item"):
            self.assertNotIn(bad, tools)

    def test_print_allowed_tools_flag(self):
        r = subprocess.run([sys.executable, str(ROOT / "codegen/claude_runner.py"), "--print-allowed-tools"], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0)
        self.assertEqual(r.stdout.strip(), claude_runner.ALLOWED_TOOLS)

    def test_powershell_scripts_are_ascii_only(self):
        for f in list((ROOT / "scripts").glob("*.ps1")) + [ROOT / "codegen/run-claude.ps1"]:
            self.assertIsNone(re.search(rb"[^\x00-\x7f]", f.read_bytes()), f"{f.name} has non-ASCII characters")

    def test_task_file_is_read_by_the_runner(self):
        with tempfile.TemporaryDirectory() as d:
            t = Path(d) / "t.md"
            t.write_text('say "hi" with quotes', encoding="utf-8")
            self.assertIn("--task-file", (ROOT / "codegen/claude_runner.py").read_text(encoding="utf-8"))
            self.assertIn("$TaskFile", (ROOT / "codegen/run-claude.ps1").read_text(encoding="utf-8"))

    def test_heal_task_covers_every_lesson_and_heal_uses_it(self):
        task = (ROOT / "codegen/tasks/heal-existing.md").read_text(encoding="utf-8")
        for needle in ("setObservationEnabled", "CORS", "webOrigins", "NotificationSecurityTest", "check_images.py", ".env.example",
                       "SMOKE TEST PASS", "PASS: deployed to rancher-desktop", "6 jobs", "gen_endpoints.py"):
            self.assertIn(needle, task)
        heal = (ROOT / "scripts/heal.ps1").read_text(encoding="utf-8")
        for needle in ("doctor.ps1", "-TaskFile", "up.ps1", "evidence.ps1 -M6", "milestone-gate M6", "--allowedTools"):
            self.assertIn(needle, heal)

    def test_run_all_starts_with_doctor_and_gates_use_runner_tools(self):
        s = (ROOT / "scripts/run-all.ps1").read_text(encoding="utf-8")
        self.assertLess(s.index("doctor.ps1"), s.index("foreach ($name in $stages.Keys)"))
        self.assertIn("--allowedTools $AllowedTools", s)

    def test_nothing_can_hang_forever_on_a_dead_docker_backend(self):
        doctor = (ROOT / "scripts/doctor.ps1").read_text(encoding="utf-8")
        self.assertIn("Wait-Job $j -Timeout", doctor)
        self.assertNotRegex(doctor, r"(?m)^\s*docker info \*> \$null\s*$")  # only inside Test-Docker's job
        for name in ("heal.ps1", "run-all.ps1"):
            s = (ROOT / "scripts" / name).read_text(encoding="utf-8")
            for line in s.splitlines():
                if "kubectl" in line and " scale " in line:
                    self.assertIn("--request-timeout", line, f"{name}: {line.strip()}")

    def test_evidence_runs_credentials_check_before_smoke(self):
        s = (ROOT / "scripts/evidence.ps1").read_text(encoding="utf-8")
        self.assertLess(s.index("check_credentials.py"), s.index("smoke_test.py"))


if __name__ == "__main__":
    unittest.main()
