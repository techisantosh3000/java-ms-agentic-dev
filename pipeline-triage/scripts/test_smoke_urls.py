"""Base-URL resolution of the smoke scripts, and the public Host header used from inside the Compose network."""
import io
import sys
import unittest
from pathlib import Path
from unittest import mock

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_ports  # noqa: E402
import check_traces  # noqa: E402
import smoke_test  # noqa: E402


class Answer(io.BytesIO):
    status = 200
    headers = mock.Mock(get_all=lambda name: [])

    def getcode(self):
        return self.status


def env(**values):
    return mock.patch.dict("os.environ", values, clear=True)


class SmokeUrlTest(unittest.TestCase):
    def resolved(self):
        seen = []
        with mock.patch.object(smoke_test, "run", lambda report, *urls: seen.extend(urls)), \
                mock.patch.object(sys, "argv", ["smoke_test.py"]), mock.patch("sys.stdout", io.StringIO()):
            smoke_test.main()
        return seen

    def test_localhost_defaults_and_environment_overrides(self):
        with env():
            self.assertEqual(["http://localhost:8080", "http://localhost:8180", "http://localhost:8087"],
                             self.resolved())
        with env(GATEWAY_URL="http://api-gateway:8080/", KEYCLOAK_URL="http://keycloak:8180",
                 BFF_URL="http://frontend:8087"):
            self.assertEqual(["http://api-gateway:8080", "http://keycloak:8180", "http://frontend:8087"],
                             self.resolved())

    def token_request(self):
        with mock.patch("urllib.request.urlopen", return_value=Answer(b'{"access_token": "t"}')) as opened:
            smoke_test.fetch_token("http://keycloak:8180", {"client_id": "c"})
        return opened.call_args.args[0]

    def test_the_token_request_sends_the_public_host_header(self):
        with env(KEYCLOAK_PUBLIC_URL="http://localhost:8180"):
            request = self.token_request()
        self.assertEqual("keycloak:8180", request.host)
        self.assertEqual("localhost:8180", request.get_header("Host"))
        with env():
            self.assertIsNone(self.token_request().get_header("Host"))

    def test_the_browser_reaches_public_origins_through_the_network(self):
        with env(KEYCLOAK_PUBLIC_URL="http://localhost:8180", BFF_PUBLIC_URL="http://localhost:8087"):
            origins = smoke_test.public_origins("http://keycloak:8180", "http://frontend:8087")
        browser = smoke_test.Browser(origins)  # outside env(): Windows needs its variables to set up SSL
        with mock.patch.object(browser.opener, "open", side_effect=lambda *a, **k: Answer()) as opened:
            for url in ("http://localhost:8087/bff/login?code=x", "http://frontend:8087/bff/session"):
                browser.send(url)
                request = opened.call_args.args[0]
                self.assertEqual("frontend:8087", request.host)
                self.assertEqual("localhost:8087", request.get_header("Host"))
        self.assertEqual(["frontend:8087"], list(browser.jars))  # one cookie jar for both names
        with env():
            self.assertEqual({}, smoke_test.public_origins("http://localhost:8180", "http://localhost:8087"))


class PortAndTraceUrlTest(unittest.TestCase):
    def test_port_targets(self):
        environ = {"GATEWAY_URL": "http://api-gateway:8080"}
        self.assertEqual(("api-gateway", 8080), check_ports.target(8080, environ=environ))
        self.assertEqual(("127.0.0.1", 8180), check_ports.target(8180, environ=environ))
        self.assertEqual(("127.0.0.1", 80), check_ports.target(80, environ=environ))
        self.assertEqual(("other", 8080), check_ports.target(8080, "other", environ))

    def test_jaeger_default_and_override(self):
        for environ, expected in (({}, "http://localhost:16686"),
                                  ({"JAEGER_URL": "http://jaeger:16686"}, "http://jaeger:16686")):
            with env(**environ), mock.patch.object(check_traces, "fetch", return_value=[]) as fetch, \
                    mock.patch("sys.stdout", io.StringIO()):
                check_traces.main(["--wait", "0"])
            self.assertEqual(expected, fetch.call_args.args[0])


class InNetworkRunTest(unittest.TestCase):
    def test_the_k3s_job_uses_the_cluster_issuer_secrets_and_policy(self):
        root = Path(__file__).resolve().parents[1]
        policy, job = yaml.safe_load_all((root / "k8s/smoke/job.yaml").read_text(encoding="utf-8"))
        pod = job["spec"]["template"]
        container = pod["spec"]["containers"][0]
        values = {e["name"]: e.get("value") for e in container["env"]}
        mounted = [i["path"] for v in pod["spec"]["volumes"] if v["name"] == "secrets"
                   for source in v["projected"]["sources"] for i in source["secret"]["items"]]
        config = (root / "k8s/base/configmap.yaml").read_text(encoding="utf-8")
        self.assertIn(f"OIDC_ISSUER: {values['KEYCLOAK_PUBLIC_URL']}/realms/triage", config)
        for name in ("TRIAGE_ORCHESTRATOR_SECRET", "TRIAGE_DEV_PASSWORD"):
            self.assertIn(name, mounted)  # a file from the Secret object, never an environment variable
            self.assertNotIn(name, values)
        allowed = policy["spec"]["ingress"][0]["from"][0]["podSelector"]["matchLabels"]
        self.assertEqual(allowed, pod["metadata"]["labels"])
        compose = (root / "docker-compose.smoke.yml").read_text(encoding="utf-8")
        self.assertIn(f"image: {container['image']}", compose)
        self.assertIn("k8s/smoke/job.yaml", (root / ".github/workflows/cd-local.yml").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
