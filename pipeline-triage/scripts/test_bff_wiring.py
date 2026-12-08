"""Checks of the browser path wiring: smoke check, Dockerfile base images, realm and compose (no Docker needed).

Run: python -m unittest discover -s scripts -p "test_bff_wiring.py"
"""
import contextlib
import io
import json
import re
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import check_images
import smoke_test

ROOT = check_images.ROOT


class FakeBrowser:
    """Answers the sign-in flow; the listing is 401 until the callback was visited."""

    def __init__(self, listing_status=200):
        self.signed_in = False
        self.listing_status = listing_status

    def send(self, url, form=None):
        if "/bff/oauth2/authorization/" in url:
            return 302, {"Location": "http://kc/auth"}, ""
        if url == "http://kc/auth":
            return 200, {}, '<form id="kc-form-login" method="post" action="http://kc/login?a=1&amp;b=2">'
        if url.startswith("http://kc/login?a=1&b=2"):
            return 302, {"Location": "http://ui/bff/login/oauth2/code/triage-bff?code=c"}, ""
        if "/bff/login/" in url:
            self.signed_in = True
            return 302, {}, ""
        if not self.signed_in:
            return 401, {}, ""
        if url.endswith("/bff/session"):
            return 200, {}, '{"username":"engineer"}'
        return self.listing_status, {}, '{"content":[]}'


class SmokeBffCheckTest(unittest.TestCase):
    def outcome(self, browser):
        report = smoke_test.Report()
        with contextlib.redirect_stdout(io.StringIO()):
            smoke_test.check_bff(report, "http://ui", "engineer", "x", browser)
        return [passed for _, passed in report.results]

    def test_session_sign_in(self):
        self.assertEqual([True, True, True], self.outcome(FakeBrowser()))
        self.assertIn(False, self.outcome(FakeBrowser(listing_status=502)))

    def test_credentials_come_from_the_secret_files_when_unset(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict("os.environ", {}, clear=True):
            (Path(tmp) / "SMOKE_VALUE").write_text("abc\n", encoding="utf-8")
            self.assertEqual("abc", smoke_test.credential("SMOKE_VALUE", [tmp]))
            self.assertIsNone(smoke_test.credential("OTHER", [tmp]))


class DockerfileImagesTest(unittest.TestCase):
    def test_base_images_are_collected_but_stage_names_are_not(self):
        with tempfile.TemporaryDirectory() as tmp:
            module = Path(tmp) / "web"
            module.mkdir()
            (module / "Dockerfile").write_text(
                "FROM node:22.12.0-alpine AS deps\nFROM deps AS build\nFROM nginx\n", encoding="utf-8")
            found = check_images.find_images(Path(tmp))
        self.assertEqual({"node:22.12.0-alpine", "nginx"}, set(found))
        self.assertIsNotNone(check_images.format_problem("nginx"))


class ModulePomsTest(unittest.TestCase):
    def test_every_java_dockerfile_copies_all_module_poms(self):
        modules = re.findall(r"<module>([^<]+)</module>", (ROOT / "pom.xml").read_text(encoding="utf-8"))
        self.assertIn("bff", modules)
        for dockerfile in ROOT.glob("*/Dockerfile"):
            text = dockerfile.read_text(encoding="utf-8")
            if "mvn" in text:
                for module in modules:
                    self.assertIn(f"COPY {module}/pom.xml {module}/", text, dockerfile.parent.name)


class RealmAndComposeTest(unittest.TestCase):
    def test_realm_accepts_the_frontend_origin_with_pkce(self):
        realm = json.loads((ROOT / "infra/local/keycloak/triage-realm.json").read_text(encoding="utf-8"))
        ui = next(c for c in realm["clients"] if c["clientId"] == "triage-ui")
        self.assertTrue(ui["publicClient"])
        self.assertEqual("S256", ui["attributes"]["pkce.code.challenge.method"])
        self.assertIn("http://localhost:8087/*", ui["redirectUris"])
        self.assertIn("http://localhost:8087", ui["webOrigins"])

    def test_bff_is_a_confidential_client_without_a_committed_secret(self):
        realm = json.loads((ROOT / "infra/local/keycloak/triage-realm.json").read_text(encoding="utf-8"))
        bff = next(c for c in realm["clients"] if c["clientId"] == "triage-bff")
        self.assertFalse(bff["publicClient"])
        self.assertEqual("${TRIAGE_BFF_CLIENT_SECRET}", bff["secret"])

    def test_compose_declares_both_ui_services(self):
        compose = (ROOT / "docker-compose.yml").read_text(encoding="utf-8")
        self.assertIn("dockerfile: bff/Dockerfile", compose)
        self.assertIn("context: ./frontend", compose)
        self.assertNotIn('profiles: ["ui"]', compose)


if __name__ == "__main__":
    unittest.main()
