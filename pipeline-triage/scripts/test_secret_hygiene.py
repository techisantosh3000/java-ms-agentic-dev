"""Repository secret hygiene: no key, JWT, bearer or password literal in a tracked (or new, not ignored) text file.

Same rules as the submission packaging (package_submission.mask_secrets). Failures name file and line, never the value.
The real .env is never opened; .env.example has its own test.
"""
import re
import subprocess
import unittest
import uuid
from urllib.parse import urlunsplit
from pathlib import Path

import package_submission as ps

ROOT = ps.ROOT
SENSITIVE = r"(?:password|passwd|secret|api_?key|access_?key|private_?key|auth_token|client_secret|webhook_url)"


def repo_files():
    out = subprocess.run(["git", "-C", str(ROOT), "ls-files", "-co", "--exclude-standard", "-z"],
                         capture_output=True, check=True).stdout.decode("utf-8", "replace")
    return sorted(p for p in out.split("\0") if p and (ROOT / p).is_file())


def read(path):
    return (ROOT / path).read_text(encoding="utf-8", errors="ignore")


def literals(text, suffix):
    """Line numbers on which the packaging rules would mask something."""
    masked, count = ps.mask_secrets(text, suffix)
    if not count:
        return []
    return [n for n, (a, b) in enumerate(zip(text.splitlines(), masked.splitlines()), 1) if a != b] or [0]


class SecretHygieneTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.files = repo_files()

    def assert_clean(self, selected):
        self.assertTrue(selected, "no file matched: was it moved or renamed?")
        hits = []
        for path in selected:
            file = ROOT / path
            suffix = file.suffix.lower()
            if file.name.startswith(".env") or suffix not in ps.TEXT_EXT or file.stat().st_size > 1_000_000:
                continue
            hits += [f"{path}:{line}" for line in literals(read(path), suffix)]
        self.assertEqual([], hits, "credential-like literals")

    def matching(self, pattern):
        return [p for p in self.files if re.search(pattern, p)]

    def test_whole_repository(self):
        self.assert_clean(self.files)

    def test_ci_workflow(self):
        self.assert_clean(self.matching(r"^\.github/workflows/ci\.yml$"))
        self.assertIn("gitleaks", read(".github/workflows/ci.yml"))

    def test_bff_gateway_client_relays_the_session_token(self):
        client = self.matching(r"^bff/.*/client/GatewayClient\.java$")
        self.assert_clean(client)
        self.assertNotRegex(read(client[0]), r'setBearerAuth\(\s*"|"Bearer ')
        self.assertIn("accessToken.value()", read(client[0]))
        self.assertRegex(read(self.matching(r"/client/SessionAccessToken\.java$")[0]), r"OAuth2\w+Manager")

    def test_sigv4_signer(self):
        signer = self.matching(r"^diagnosis-service/.*/archive/SigV4Signer\.java$")
        self.assert_clean(signer)
        self.assertNotRegex(read(signer[0]), r'(?:accessKey|secretKey)\s*=\s*"')
        self.assertIn("SIGNING_ALGORITHM", read(signer[0]))

    def test_terraform_aws(self):
        self.assert_clean(self.matching(r"^infra/terraform/aws/"))

    def test_terraform_aws_main(self):
        main = self.matching(r"^infra/terraform/aws/main\.tf$")
        self.assert_clean(main)
        self.assertRegex(read(main[0]), r"log_archive_secret_key\s*=\s*module\.")

    def test_terraform_cache_token_is_generated_and_sensitive(self):
        self.assert_clean(self.matching(r"^infra/terraform/aws/modules/cache/"))
        variable = re.search(r'variable "auth_token" \{(.*?)\n\}',
                             read("infra/terraform/aws/modules/cache/variables.tf").replace("\r\n", "\n"), re.S).group(1)
        self.assertIn("sensitive = true", variable)
        self.assertNotIn("default", variable)
        self.assertRegex(read("infra/terraform/aws/modules/secrets/outputs.tf"),
                         r'(?s)redis_auth_token.*?random_password\.this\["redis_auth"\]')

    def test_terraform_secrets_have_no_default_value(self):
        offenders = []
        for path in self.matching(r"^infra/terraform/.*\.tf$"):
            for name, body in re.findall(r'variable "([^"]+)" \{(.*?)\n\}', read(path).replace("\r\n", "\n"), re.S):
                default = re.search(r"^\s*default\s*=\s*(.+?)\s*$", body, re.M)
                if re.search(SENSITIVE, name) and not name.endswith("_name") and default and default.group(1) != "null":
                    offenders.append(f"{path}: {name}")
        self.assertEqual([], offenders)
        self.assertNotRegex(read("infra/terraform/aws/variables.tf"), r'variable "slack_webhook_url" \{[^}]*default')

    def test_terraform_state_and_variable_files_are_not_in_the_repository(self):
        self.assertEqual([], self.matching(r"\.tfstate|(^|/)terraform\.tfvars$|\.auto\.tfvars$"))
        self.assertIn("*.tfstate*", read(".gitignore").splitlines())

    def test_smoke_test_script(self):
        self.assert_clean(self.matching(r"^scripts/smoke_test\.py$"))

    def test_test_sources(self):
        self.assert_clean(self.matching(r"(^|/)src/test/"))

    def test_compose(self):
        self.assert_clean(self.matching(r"^docker-compose.*\.yml$"))
        defaults = re.findall(r"\$\{(\w*(?:PASSWORD|SECRET|TOKEN|SECRET_KEY)\w*):?-[^}]+\}", read("docker-compose.yml"))
        self.assertEqual([], defaults, "secret variables with a default value")

    def test_kubernetes_manifests(self):
        manifests = self.matching(r"^k8s/.*\.ya?ml$")
        self.assert_clean(manifests)
        self.assertEqual([], [p for p in manifests if re.search(r"(?m)^kind:\s*Secret\s*$", read(p))])

    def test_keycloak_realm(self):
        realm = self.matching(r"-realm\.json$")
        self.assert_clean(realm)
        for path in realm:
            for key, value in re.findall(r'"(secret|value)"\s*:\s*"([^"]*)"', read(path)):
                self.assertRegex(value, r"^\$\{\w+\}$", f"{path}: literal {key}")

    def test_documentation_and_examples(self):
        self.assert_clean(self.matching(r"\.md$|^api-explorer/|\.example$|\.template$"))

    def test_env_example_holds_names_only(self):
        offenders = []
        for number, line in enumerate(read(".env.example").splitlines(), 1):
            found = re.match(r"\s*([A-Z0-9_]*(?:PASSWORD|SECRET|TOKEN|API_KEY|WEBHOOK_URL)[A-Z0-9_]*)\s*=\s*(.*)$", line)
            if found and found.group(2).strip() not in ("", "change-me") and not found.group(2).startswith("<"):
                offenders.append(f".env.example:{number}: {found.group(1)}")
        self.assertEqual([], offenders, "copy infra/local/env.template over .env.example")

    def test_rules_still_catch_literals_in_code_and_configuration(self):
        """Guards the exemptions for code references: real literals must still be found. Values are built here."""
        value = "s3cr3t" + "Value9"
        cases = [(".java", 'String password = "%s";' % value),
                 (".java", 'String header = "password=" + "x"; String apiKey = "%s";' % value),
                 (".py", 'password = load("%s")' % value),
                 (".yml", "client_secret: %s" % value),
                 (".yml", "password: %s;" % value),
                 (".sh", "DB_PASSWORD=%s" % value),
                 (".example", "DB_PASSWORD=%s-x" % value),
                 (".sql", "SET app.password = '%s';" % value),
                 (".tf", 'password = "%s"' % value),
                 (".json", '"client_secret": "%s"' % value)]
        for suffix, line in cases:
            masked, count = ps.mask_secrets(line, suffix)
            self.assertTrue(count and value not in masked, f"missed a literal in a {suffix} case: {line.split(value)[0]}")

    def test_an_empty_assignment_does_not_swallow_the_next_line(self):
        empty = "\n".join(["DB_PASSWORD=", "OTHER_PASSWORD=", "LLM_PROVIDER=stub", ""])
        self.assertEqual((empty, 0), ps.mask_secrets(empty, ".template"))
        value = "s3cr3t" + "Value9"
        for line in ("DB_PASSWORD= %s" % value, "password:\n  %s" % value):
            masked, count = ps.mask_secrets(line, ".yml")
            self.assertTrue(count and value not in masked, "missed a literal")

    def test_diagnosis_service_test_fixtures(self):
        self.assert_clean(self.matching(r"^diagnosis-service/src/test/"))

    def test_exemptions_do_not_hide_a_literal_of_the_same_shape(self):
        """One negative case per code-reference exemption. Values are built here."""
        value = "s3cr3t" + "Value9"
        cases = [(".yml", "JWT_SECRET_URI: " + urlunsplit(("https", "user:" + value + "@host.test", "", "", ""))),
                 (".yml", "client_secret: %s" % value),
                 (".java", 'String token = "%s";' % value),
                 (".ts", "const token = '%s';" % value),
                 (".tf", 'secret_key = sha256("%s")' % value),
                 (".sql", "CREATE ROLE a LOGIN PASSWORD '%s';" % value),
                 (".json", '"token": "%s"' % value),
                 (".sh", 'API_TOKEN="$' + "{API_TOKEN:-%s}\"" % value),
                 (".py", 'token = os.getenv("API_TOKEN", "%s")' % value),
                 (".java", '.header("Author' 'ization", "Bear' 'er %s")' % value),
                 (".java", 'String tok' 'en = "/%s/%s";' % (value, uuid.uuid4().hex[:16]))]
        for suffix, line in cases:
            masked, count = ps.mask_secrets(line, suffix)
            self.assertTrue(count and value not in masked, f"missed a literal in a {suffix} case: {line.split(value)[0]}")


if __name__ == "__main__":
    unittest.main()
