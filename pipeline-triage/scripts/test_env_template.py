"""infra/local/env.template is the source of .env.example: behaviour settings only, never a secret."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def template():
    return dict(re.findall(r"(?m)^([A-Z][A-Z0-9_]*)=(.*?)\s*$", read("infra/local/env.template")))


class EnvTemplateTest(unittest.TestCase):
    def test_defines_every_variable_compose_cannot_default(self):
        # ${NAME} and ${NAME:?message}; "$$NAME" is expanded inside the container, not by compose.
        required = set(re.findall(r"(?<!\$)\$\{([A-Z][A-Z0-9_]*)(?:\}|:?\?)", read("docker-compose.yml")))
        self.assertEqual(set(), required - set(template()))

    def test_holds_no_secret_variable(self):
        self.assertEqual([], sorted(n for n in template() if re.search(r"PASSWORD|SECRET|TOKEN|API_KEY|WEBHOOK_URL", n)))

    def test_every_start_path_creates_the_secret_files_first(self):
        for script in ("scripts/up.ps1", "scripts/up.sh", "scripts/deploy_local.ps1", "scripts/doctor.ps1"):
            self.assertIn("triage_secrets.py init", read(script), script)

    def test_no_deployment_path_relaxes_the_secret_strength_check(self):
        files = [*ROOT.glob("docker-compose*.yml"), *ROOT.glob("k8s/**/*.yaml"), *ROOT.glob(".github/workflows/*.yml")]
        self.assertEqual([], [f.name for f in files if "local-insecure" in f.read_text(encoding="utf-8")])


if __name__ == "__main__":
    unittest.main()
