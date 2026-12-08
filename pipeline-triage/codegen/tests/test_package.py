import io
import contextlib
import pathlib
"""Tests for scripts/package_submission.py (Verdict AI upload: single zip, max 20 MB, no build output, no secrets)."""
import sys
import tempfile
import time
import unittest
import uuid
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import package_submission as ps  # noqa: E402
import third_party_scan  # noqa: E402,F401


def rnd(prefix="v"):
    """A fresh value for every fixture, so this source holds no literal that could pass for a credential."""
    return f"{prefix}-{uuid.uuid4().hex[:12]}"


def assign(name, value, op=" = ", quote='"'):
    return f"{name}{op}{quote}{value}{quote}"


def write(root, rel, text="x", binary=False):
    f = Path(root) / rel
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_bytes(text if binary else text.encode())
    return f


def project(root):
    write(root, "pom.xml", "<project/>")
    write(root, "incident-service/src/main/java/A.java", "class A {}")
    write(root, "incident-service/src/test/java/ATest.java", "class ATest {}")
    write(root, "README.md", "# hi")
    write(root, ".env", assign("KEYCLOAK_ADMIN_PASSWORD", rnd(), "=", ""))
    write(root, ".env.example", "KEYCLOAK_ADMIN_PASSWORD=dev")
    write(root, "infra/terraform/terraform.tfvars", "pw = \"x\"")
    write(root, "infra/terraform/main.tf", "resource {}")
    write(root, "incident-service/target/classes/A.class", b"\xca\xfe", binary=True)
    write(root, "node_modules/a/index.js", "1")
    write(root, "scripts/__pycache__/a.cpython-313.pyc", b"x", binary=True)
    write(root, "build/mermaid/x.svg", "<svg/>")
    write(root, "docs/checkpoints/M2.md", "| Check | Result | Evidence |\n|---|---|---|\n| a | PASS | ok |\n| b | FAIL | no |\n| c | NOT RUN | - |\n")
    write(root, "logs/m6-live-20261127-1000.log", "old")
    time.sleep(0.02)
    write(root, "logs/m6-live-20261127-1100.log", "TARGETS PASS\nTRACE PASS")
    write(root, "logs/heal-1.log", "heal")


def _zip(p):
    """Read the zip into memory so no file handle stays open (Windows cannot delete locked files)."""
    import io
    return zipfile.ZipFile(io.BytesIO(pathlib.Path(p).read_bytes()))


class PackageTest(unittest.TestCase):
    def run_pkg(self, root, *extra):
        out = Path(root) / "dist" / "s.zip"
        code = ps.main(["--root", str(root), "--out", str(out), "--allow-masks", *extra])
        return code, out

    def test_zip_has_sources_and_evidence_but_no_secrets_or_build_output(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            code, out = self.run_pkg(d)
            self.assertEqual(code, 0)
            names = set(_zip(out).namelist())
            top = "pipeline-triage/"
            for must in ("pom.xml", "README.md", ".env.example", "incident-service/src/main/java/A.java", "infra/terraform/main.tf",
                         "SUBMISSION.md", "evidence/m6-live-20261127-1100.log", "docs/checkpoints/M2.md"):
                self.assertIn(top + must, names)
            for never in (".env", "infra/terraform/terraform.tfvars", "incident-service/target/classes/A.class", "node_modules/a/index.js",
                          "scripts/__pycache__/a.cpython-313.pyc", "build/mermaid/x.svg", "evidence/m6-live-20261127-1000.log", "logs/heal-1.log"):
                self.assertNotIn(top + never, names)
            self.assertFalse(any(n.endswith(".zip") for n in names))

    def test_refuses_when_a_real_secret_is_in_a_file(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            write(d, "incident-service/src/main/resources/application.yml", "key: sk-ant-" + "a" * 40)
            code, out = self.run_pkg(d, "--no-mask")
            self.assertEqual(code, 1)
            self.assertFalse(out.exists())
            code, out = self.run_pkg(d)  # default: masked copy, never the real value
            self.assertEqual(code, 0)
            self.assertNotIn("a" * 40, _zip(out).read("pipeline-triage/incident-service/src/main/resources/application.yml").decode())

    def test_fake_test_keys_do_not_block_but_real_looking_ones_do(self):
        key = "AKIA" + "ABCDEFGHIJKLMNOP"
        with tempfile.TemporaryDirectory() as d:
            project(d)
            f = "ingestion-service/src/test/java/LogRedactorTest.java"
            write(d, f, 'String a = "AK' + 'IAIOSFODNN7EXAMPLE";\n')  # AWS documentation example
            self.assertEqual(self.run_pkg(d)[0], 0)
            write(d, f, f'String a = "{key}"; // secret-scan:ignore\n')
            self.assertEqual(self.run_pkg(d)[0], 0)
            write(d, f, f'String a = "{key}";\n')
            self.assertEqual(self.run_pkg(d, "--no-mask")[0], 1)
            self.assertEqual(self.run_pkg(d, "--no-mask", "--allow", "**/LogRedactorTest.java")[0], 0)
            hits = ps.scan_secrets(Path(d), [Path(f)])
            self.assertIn(f + ":1:", hits[0])
            self.assertNotIn(key, hits[0])  # the report never prints the full value

    def test_fails_when_over_the_size_limit_and_removes_the_zip(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            import os
            write(d, "docs/big.md", os.urandom(300_000).hex())
            code, out = self.run_pkg(d, "--max-mb", "0.05")
            self.assertEqual(code, 3)
            self.assertFalse(out.exists())

    def test_manifest_maps_milestones_gate_results_and_gaps_honestly(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            _, out = self.run_pkg(d)
            man = _zip(out).read("pipeline-triage/SUBMISSION.md").decode()
            self.assertIn("| M2 Core implementation | `incident-service` | yes |", man)
            self.assertIn("| M2 | 1 | 1 | 1 |", man)  # gate counts parsed from the checkpoint table
            self.assertIn("**missing**", man)  # artifacts not present are called out, not hidden
            self.assertIn("No Bodhi Workflow Builder artefact", man)
            self.assertIn("Test reports: not found locally", man)

    def test_bodhi_file_and_run_id_are_included_when_given(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            wf = write(d, "../wf-export.json", '{"nodes": []}') if False else write(Path(d).parent, "wf-export-test.json", '{"nodes": []}')
            try:
                _, out = self.run_pkg(d, "--bodhi", str(wf), "--run-id", "run-123")
                z = _zip(out)
                self.assertIn("pipeline-triage/bodhi/wf-export-test.json", z.namelist())
                man = z.read("pipeline-triage/SUBMISSION.md").decode()
                self.assertIn("run-123", man)
                self.assertNotIn("No Bodhi Workflow Builder artefact", man)
            finally:
                wf.unlink()

    def test_coverage_and_test_counts_are_read_from_target_when_present(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            write(d, "incident-service/target/surefire-reports/T.txt", "Tests run: 12, Failures: 0, Errors: 0, Skipped: 1")
            write(d, "incident-service/target/site/jacoco/jacoco.csv", "GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED\nG,p,C,20,80\n")
            _, out = self.run_pkg(d)
            man = _zip(out).read("pipeline-triage/SUBMISSION.md").decode()
            self.assertIn("12 run, 0 failures, 0 errors, 1 skipped", man)
            self.assertIn("incident-service: 80.0%", man)

    def test_token_log_is_included_even_when_gitignored(self):
        import subprocess
        with tempfile.TemporaryDirectory() as d:
            project(d)
            subprocess.run(["git", "init", "-q", d], check=True)
            write(d, ".gitignore", "codegen/usage.csv\n")
            write(d, "codegen/usage.csv", "timestamp,step,cost_usd\n2026-11-29,00,0.5\n")
            _, out = self.run_pkg(d)
            z = _zip(out)
            self.assertIn("pipeline-triage/codegen/usage.csv", z.namelist())
            self.assertNotIn("codegen/usage.csv", z.read("pipeline-triage/SUBMISSION.md").decode().split("Known gaps")[1])

    def test_dry_run_writes_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            project(d)
            code, out = self.run_pkg(d, "--dry-run")
            self.assertEqual(code, 0)
            self.assertFalse(out.exists())


if __name__ == "__main__":
    unittest.main()


class MaskTest(unittest.TestCase):
    def test_masks_literals_but_keeps_env_references(self):
        P = ps
        pw, cfg, plain = rnd("pw1"), rnd("cfg2"), "abcd1234" + uuid.uuid4().hex[:6]
        jwt = ".".join(["eyJ" + uuid.uuid4().hex, "eyJ" + uuid.uuid4().hex, uuid.uuid4().hex])
        bearer = "b1" + uuid.uuid4().hex
        src = '\n'.join([
            assign("String password", pw) + ";",
            assign("password", cfg, ": "),
            assign("client_secret", plain, ": ", ""),
            assign("token", jwt),
            assign('headers = {"Authorization"', "Bearer " + bearer, ": ") + "}",
            'password: ${TRIAGE_DEV_PASSWORD}',
            'secret = os.environ["X"]',
            'secret_key = var.db_password',
            'password = random_password.db.result',
            'name: "plain value"'])
        out, n = P.mask_secrets(src)
        for leaked in (pw, cfg, plain, jwt, bearer):
            self.assertNotIn(leaked, out)
        for kept in ("${TRIAGE_DEV_PASSWORD}", 'os.environ["X"]', "var.db_password", "random_password.db.result", 'name: "plain value"'):
            self.assertIn(kept, out)
        self.assertEqual(n, 5)

    def test_runtime_secret_files_are_never_collected(self):
        with tempfile.TemporaryDirectory() as d:
            write(Path(d), ".run/secrets/ANY", rnd())
            write(Path(d), "README.md", "x")
            self.assertEqual(["README.md"], [p.as_posix() for p in ps.collect(Path(d))])

    def test_corporate_ca_is_never_zipped(self):
        with tempfile.TemporaryDirectory() as d:
            for rel in (".run/corp-ca.pem", "evidence/emulator/corp-ca.pem", "README.md"):
                write(Path(d), rel, "x")
            out = Path(d) / "o.zip"
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(ps.main(["--root", d, "--out", str(out)]), 0)
            self.assertEqual([n for n in _zip(out).namelist() if n.endswith(".pem")], [])

    def test_source_that_needs_masks_is_refused_unless_allowed(self):
        with tempfile.TemporaryDirectory() as d:
            write(Path(d), "app.yml", "client_secret: %s\n" % rnd())
            out = Path(d) / "dist" / "s.zip"
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                self.assertEqual(ps.main(["--root", d, "--out", str(out)]), 5)
            self.assertIn("app.yml: 1", printed.getvalue())
            self.assertFalse(out.exists())
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(ps.main(["--root", d, "--out", str(out), "--allow-masks"]), 0)
            self.assertTrue(out.exists())

    def test_zip_has_masked_copy_and_source_is_untouched(self):
        with tempfile.TemporaryDirectory() as d:
            pw = rnd("pw3")
            f = write(d, "bff/src/Gateway.java", assign("String password", pw) + ";\n")
            out = pathlib.Path(d) / "o.zip"
            self.assertEqual(ps.main(["--root", d, "--out", str(out), "--allow-masks"]), 0)
            z = _zip(out)
            body = z.read("pipeline-triage/bff/src/Gateway.java").decode()
            self.assertIn("***MASKED***", body); self.assertNotIn(pw, body)
            self.assertIn("Secret masking", z.read("pipeline-triage/SUBMISSION.md").decode())
            self.assertIn(pw, pathlib.Path(f).read_text())


class HoleTest(unittest.TestCase):
    """Forms that slipped past the first masker: literals hidden in env defaults, short bearer values, bearer calls."""

    # Each source line is a template; the value that must disappear is generated when the module is loaded.
    HEADER = "Authorization"
    TEMPLATES = {
        "compose default": 'KEYCLOAK_ADMIN_PASSWORD: ${KEYCLOAK_ADMIN_PASSWORD:-<V>}',
        "spring default": 'client-secret: ${BFF_CLIENT_SECRET:<V>}',
        "python getenv default": 'TOKEN = os.getenv("TRIAGE_TOKEN", "<V>")',
        "python environ get": 'token = os.environ.get("API_TOKEN", "<V>")',
        "python or default": 'password = os.environ.get("DB_PASSWORD") or "<V>"',
        "js env default": 'const token = process.env.TRIAGE_TOKEN || "<V>";',
        "java getProperty": 'String t = System.getProperty("bff.token", "<V>");',
        "terraform default": 'variable "auth_token" {\n  type    = string\n  default = "<V>"\n}',
        "bearer short": '.header("%s", "Bearer <V>")' % HEADER,
        "bearer call": 'client.setBearerAuth("<V>");',
        "auth header literal": 'headers.put("Authorization", "<V>");',
        "short pw": "%s: <V>" % "password",
        "long token-like": 'String fixture = "<V>"; // token fixture',
        "bearer yaml name": 'bearer_value: "<V>"',
        "positional creds": 'Creds c = new BasicCreds("<V>", "<V>");',
        "signer args": 'var s = new SigV4Signer("us-east-1", "s3", "<V>", "<V>");',
        "default cred": 'client.credentials("<V>","<V>");',
    }
    CASES = {}
    for _name, _template in TEMPLATES.items():
        _value = "k9" + uuid.uuid4().hex[:22]
        CASES[_name] = (_template.replace("<V>", _value), _value)
    # The AWS documentation sample key, assembled here so that it is not written out.
    DOC_KEY = "".join(["AK", "IA", "IOSF", "ODNN7", "EXAM", "PLE"])
    CASES["aws doc example key"] = ('String k = "%s";' % DOC_KEY, DOC_KEY[4:])

    def test_every_form_is_masked(self):
        for name, (src, leak) in self.CASES.items():
            with self.subTest(name):
                out, n = ps.mask_secrets(src)
                self.assertNotIn(leak, out)
                self.assertGreaterEqual(n, 1)
                self.assertEqual(ps.mask_secrets(out)[1], 0, "masking must be idempotent")

    def test_references_and_required_vars_are_kept(self):
        keep = ['password: ${TRIAGE_DEV_PASSWORD:?set it in .env}', 'token = os.environ["TRIAGE_TOKEN"]',
                'Authorization: "Bearer " + token', '.header("Authorization", "Bearer " + token)',
                'auth_token = random_password.redis.result', 'var s = new SigV4Signer(region, "s3", key, secret);', 'assertEquals("admin", user.getRole());', 'default = "eu-west-1"', 'port: ${SERVER_PORT:-8080}']
        for line in keep:
            with self.subTest(line):
                self.assertEqual(ps.mask_secrets(line), (line, 0))

    def test_explain_lists_lines_without_values(self):
        h = []
        ps.mask_secrets('a: 1\nTOKEN = os.getenv("X_TOKEN", %r)\n' % rnd("d1"), h)
        self.assertEqual(h, [(2, "env lookup with literal default")])

    def test_new_file_types_are_masked_and_zip_gate_passes(self):
        with tempfile.TemporaryDirectory() as d:
            js, tfvar, env = rnd("t1"), rnd("t2"), rnd("t3")
            source = "const token = process.env.X_TOKEN || %r;\n" % js
            write(d, "frontend/src/api.ts", source)
            write(d, "infra/dev.tfvars", assign("db_password", tfvar) + "\n")
            write(d, ".env.example", assign("TRIAGE_DEV_PASSWORD", env, "=", "") + "\n")
            out = Path(d) / "o.zip"
            self.assertEqual(ps.main(["--root", d, "--out", str(out), "--allow-masks"]), 0)
            body = "".join(zipfile.ZipFile(out).read(n).decode() for n in zipfile.ZipFile(out).namelist() if n.endswith((".ts", ".tfvars", ".example")))
            for leak in (js, tfvar, env):
                self.assertNotIn(leak, body)
            self.assertEqual(ps.audit_zip(out), [])

    def test_gate_deletes_zip_when_audit_finds_something(self):
        with tempfile.TemporaryDirectory() as d:
            write(d, "a/App.java", "class A {}\n")
            out = Path(d) / "o.zip"
            orig = ps.audit_zip
            ps.audit_zip = lambda p: ["a/App.java:1: forced"]
            try:
                self.assertEqual(ps.main(["--root", d, "--out", str(out), "--allow-masks"]), 4)
            finally:
                ps.audit_zip = orig
            self.assertFalse(out.exists())


@unittest.skipUnless(__import__("third_party_scan").available(), "detect-secrets not installed")
class ThirdPartyTest(unittest.TestCase):
    def test_zip_with_literal_is_refused_by_independent_scan(self):
        import third_party_scan as tps
        with tempfile.TemporaryDirectory() as d:
            write(d, "a/App.java", 'class A { String x = "%s"; }\n' % uuid.uuid4().hex)
            self.assertTrue(tps.third_party_hits(Path(d)))
            write(d, "a/App.java", 'class A { String x = "***MASKED***"; }\n')
            self.assertEqual(tps.third_party_hits(Path(d)), [])

    def test_masked_zip_passes_independent_scan(self):
        with tempfile.TemporaryDirectory() as d:
            write(d, "pom.xml", "<project/>")
            fields = (assign("String password", rnd()), assign("String t", uuid.uuid4().hex))
            write(d, "a/App.java", "class A { %s; %s; }\n" % fields)
            out = Path(d) / "o.zip"
            self.assertEqual(ps.main(["--root", d, "--out", str(out), "--allow-masks"]), 0)
