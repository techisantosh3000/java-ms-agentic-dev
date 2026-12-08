"""Tests for the lessons-learned tooling: image check, Prometheus/Jaeger evidence, explorer server, endpoints doc, prompts.
Run: python -m unittest discover -s codegen/tests -v"""
import http.client
import json
import re
import subprocess
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))

import check_images  # noqa: E402
import check_targets  # noqa: E402
import check_traces  # noqa: E402
import explorer  # noqa: E402


class FakeHandler(BaseHTTPRequestHandler):
    payloads: dict = {}

    def do_GET(self):  # noqa: N802
        for prefix, body in self.payloads.items():
            if self.path.startswith(prefix):
                data = json.dumps(body).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(data)
                return
        self.send_error(404)

    def log_message(self, *a):
        pass


def serve(payloads):
    handler = type("H", (FakeHandler,), {"payloads": payloads})
    srv = HTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, f"http://127.0.0.1:{srv.server_port}"


class CheckImagesTest(unittest.TestCase):
    def test_flags_latest_and_missing_tags_but_not_local_or_templated(self):
        self.assertIsNotNone(check_images.format_problem("redis"))
        self.assertIsNotNone(check_images.format_problem("redis:latest"))
        self.assertIsNone(check_images.format_problem("redis:7-alpine"))
        self.assertIsNone(check_images.format_problem("triage/ingestion-service:local"))
        self.assertIsNone(check_images.format_problem("ghcr.io/OWNER/REPO/x:TAG"))
        self.assertIsNone(check_images.format_problem("${REGISTRY}/x:1"))

    def test_finds_images_in_compose_k8s_and_terraform_and_uses_docker_manifest(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "k8s").mkdir()
            (root / "docker-compose.yml").write_text("services:\n  j:\n    image: jaegertracing/all-in-one:1.62\n")
            (root / "k8s" / "a.yaml").write_text("      - image: redis:7-alpine\n")
            found = check_images.find_images(root)
            self.assertEqual(set(found), {"jaegertracing/all-in-one:1.62", "redis:7-alpine"})
            fake = root / "fakedocker.py"
            fake.write_text("import sys\nsys.exit(0 if '1.62.0' in sys.argv[-1] or 'redis' in sys.argv[-1] else 1)\n")
            ok, _ = check_images.exists("redis:7-alpine", str(root / "none"))
            self.assertFalse(ok)  # missing docker binary is reported, not raised

    def test_rate_limit_is_accepted_only_for_an_image_present_locally(self):
        def docker(local, message):
            def run(cmd, **_):
                if cmd[1] == "image":
                    return subprocess.CompletedProcess(cmd, 0 if local else 1, "", "")
                return subprocess.CompletedProcess(cmd, 1, "", message)
            return mock.patch.object(check_images.subprocess, "run", run)

        with docker(True, "toomanyrequests: pull rate limit"):
            self.assertTrue(check_images.exists("redis:7-alpine", "docker")[0])
        with docker(False, "toomanyrequests: pull rate limit"):
            self.assertFalse(check_images.exists("redis:7-alpine", "docker")[0])
        with docker(True, "no such manifest"):
            self.assertFalse(check_images.exists("redis:7-alpine", "docker")[0])

    def test_cli_exit_codes_offline(self):
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "docker-compose.yml").write_text("services:\n  a:\n    image: nginx:latest\n")
            r = subprocess.run([sys.executable, str(ROOT / "scripts/check_images.py"), "--offline", "--root", d], capture_output=True, text=True)
            self.assertEqual(r.returncode, 1)
            (Path(d) / "docker-compose.yml").write_text("services:\n  a:\n    image: nginx:1.27.2\n")
            r = subprocess.run([sys.executable, str(ROOT / "scripts/check_images.py"), "--offline", "--root", d], capture_output=True, text=True)
            self.assertEqual(r.returncode, 0, r.stdout)


class DeployScriptsTest(unittest.TestCase):
    def test_deploy_supplies_a_dev_password_that_an_old_tfvars_lacks(self):
        for name in ("deploy-local.ps1", "deploy-local.sh"):
            text = (ROOT / "scripts" / name).read_text(encoding="utf-8")
            supplied = text.index("TF_VAR_triage_dev_password")
            self.assertLess(supplied, text.index("apply -auto-approve"), name)
            self.assertIn("--ignore-not-found", text, name)


class ManifestLessonsTest(unittest.TestCase):
    def read(self, path):
        return (ROOT / path).read_text(encoding="utf-8")

    def test_a_changed_realm_is_imported_into_a_new_database(self):
        self.assertIn("subPath: realm-v2", self.read("k8s/base/keycloak.yaml"))
        self.assertIn('triage.realm-version: "2"', self.read("docker-compose.yml"))

    def test_no_namespace_wide_allow_overrides_the_per_service_network_policies(self):
        terraform = self.read("infra/terraform/modules/namespace/main.tf")
        self.assertNotIn('"allow-same-namespace"', terraform)
        self.assertNotIn('"allow-from-traefik"', terraform)
        policies = self.read("k8s/base/networkpolicy.yaml")
        self.assertIn("name: default-deny", policies)
        self.assertEqual(policies.count("app.kubernetes.io/name: traefik"), 4)


class EvidenceScriptsTest(unittest.TestCase):
    def test_targets_pass_only_when_all_six_up(self):
        t = [{"scrapePool": f"s{i}", "health": "up", "lastError": ""} for i in range(6)]
        srv, base = serve({"/api/v1/targets": {"data": {"activeTargets": t}}})
        self.assertEqual(check_targets.main(["--prom", base, "--wait", "0"]), 0)
        srv.shutdown()
        t[0]["health"] = "down"
        srv, base = serve({"/api/v1/targets": {"data": {"activeTargets": t}}})
        self.assertEqual(check_targets.main(["--prom", base, "--wait", "0"]), 1)
        srv.shutdown()

    def test_targets_fail_when_unreachable(self):
        self.assertEqual(check_targets.main(["--prom", "http://127.0.0.1:1", "--wait", "0"]), 1)

    def test_trace_requires_all_five_services_in_one_trace(self):
        five = ["ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service"]
        full = {"spans": [1] * 9, "processes": {f"p{i}": {"serviceName": s} for i, s in enumerate(five)}}
        partial = {"spans": [1] * 3, "processes": {"p0": {"serviceName": five[0]}, "p1": {"serviceName": five[1]}}}
        srv, base = serve({"/api/traces": {"data": [partial, full]}})
        self.assertEqual(check_traces.main(["--jaeger", base, "--wait", "0"]), 0)
        srv.shutdown()
        srv, base = serve({"/api/traces": {"data": [partial]}})
        self.assertEqual(check_traces.main(["--jaeger", base, "--wait", "0"]), 1)
        srv.shutdown()


class ExplorerTest(unittest.TestCase):
    def test_serves_only_explorer_and_specs(self):
        srv = explorer.make_server(0)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        port = srv.server_port

        def get(path):
            c = http.client.HTTPConnection("127.0.0.1", port)
            c.request("GET", path)
            r = c.getresponse()
            r.read()
            return r.status

        self.assertEqual(get("/api-explorer/index.html"), 200)
        self.assertEqual(get("/api/openapi/incident-service.yaml"), 200)
        self.assertEqual(get("/.env"), 404)
        self.assertEqual(get("/CLAUDE.md"), 404)
        self.assertEqual(get("/api-explorer/../CLAUDE.md"), 404)
        self.assertEqual(get("/infra/terraform/terraform.tfvars"), 404)
        srv.shutdown()

    def test_page_references_every_spec_and_both_environments(self):
        html = (ROOT / "api-explorer/index.html").read_text(encoding="utf-8")
        for spec in (ROOT / "api/openapi").glob("*.yaml"):
            self.assertIn(f"/api/openapi/{spec.name}", html)
        for needle in ("localhost:8080", "localhost:8180", "triage.localhost", "auth.localhost", "triage-ui", "orchestrator-airflow"):
            self.assertIn(needle, html)


class EndpointsDocTest(unittest.TestCase):
    def test_doc_is_generated_and_in_sync(self):
        try:
            import yaml  # noqa: F401
        except ImportError:
            self.skipTest("PyYAML missing")
        r = subprocess.run([sys.executable, str(ROOT / "scripts/gen_endpoints.py"), "--check"], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout)
        text = (ROOT / "docs/ENDPOINTS.md").read_text(encoding="utf-8")
        self.assertNotIn("see docs/05-security.md", text)  # every operation has a role mapped
        self.assertIn("http://localhost:8088/api-explorer/index.html", text)


class PipelineLessonsTest(unittest.TestCase):
    def prompt(self, name):
        return next((ROOT / "codegen/prompts").glob(f"{name}-*.md")).read_text(encoding="utf-8")

    def test_prompts_carry_the_lessons(self):
        self.assertIn("NotificationSecurityTest", self.prompt("12"))
        self.assertIn("CORS", self.prompt("13"))
        p17, p18, p19 = self.prompt("17"), self.prompt("18"), self.prompt("19")
        self.assertIn(".env.example", p17)
        self.assertIn("--wait-timeout 300", p17)
        self.assertIn("SMOKE TEST PASS", p17)
        self.assertIn("check_images.py --offline", p17.split("---")[1])
        self.assertIn("check_images.py", p18)
        self.assertIn("PASS: deployed to rancher-desktop", p18)
        self.assertIn("check_targets.py", p19)

    def test_gate_is_evidence_based_and_never_deploys(self):
        s = (ROOT / ".claude/skills/milestone-gate/SKILL.md").read_text(encoding="utf-8")
        self.assertIn("NEVER run deploy scripts", s)
        self.assertIn("logs/m5-deploy-*.log", s)
        self.assertIn("logs/m6-live-*.log", s)
        self.assertIn("TARGETS PASS", s)
        self.assertIn("TRACE PASS", s)

    def test_claude_md_and_lessons_doc_and_run_all_exist(self):
        self.assertIn("docs/LESSONS.md", (ROOT / "CLAUDE.md").read_text(encoding="utf-8"))
        lessons = (ROOT / "docs/LESSONS.md").read_text(encoding="utf-8")
        self.assertGreaterEqual(len(re.findall(r"^\| L?\d+ ", lessons, re.M)), 14)
        run_all = (ROOT / "scripts/run-all.ps1").read_text(encoding="utf-8")
        for step in ("00,01,02,03,04,05,06,07,08,09,10,11,12,13", '"14"', '"15,16"', '"17,18"', '"19"', '"20"'):
            self.assertIn(step, run_all)
        self.assertIn("milestone-gate", run_all)
        self.assertNotIn("agy -", run_all)  # Antigravity is never invoked by the pipeline

    def test_every_prompt_still_parses_and_ids_are_unique(self):
        ids = []
        for f in sorted((ROOT / "codegen/prompts").glob("*.md")):
            head = f.read_text(encoding="utf-8").split("---")[1]
            ids.append(re.search(r"^id:\s*(\S+)", head, re.M).group(1))
            self.assertRegex(head, r"(?m)^verify:")
        self.assertEqual(len(ids), len(set(ids)))
        self.assertEqual(len(ids), 21)

    def test_permission_script_only_adds_read_only_commands_and_deny_rules_remain(self):
        script = (ROOT / "scripts/apply-permissions.ps1").read_text(encoding="utf-8")
        for bad in ("delete", "apply", "push", "destroy", "prune"):
            self.assertNotIn(f"Bash(kubectl {bad}", script)
        settings = json.loads((ROOT / ".claude/settings.json").read_text(encoding="utf-8-sig"))
        self.assertIn("Bash(kubectl delete *)", settings["permissions"]["deny"])


if __name__ == "__main__":
    unittest.main()
