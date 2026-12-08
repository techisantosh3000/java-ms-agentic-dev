"""Trivy in a container: optional corporate CA, cached database, same gate, verification never disabled."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FILES = {"scripts/emulator_pipeline.ps1": 1, "scripts/emulator_pipeline.sh": 1, ".github/workflows/ci.yml": 2}


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8")


def runs(text):
    """Each `docker run` command that starts Trivy, with continuation lines joined."""
    joined = re.sub(r"\\\r?\n\s*", " ", text)
    return [line for line in joined.splitlines() if "docker run" in line and "aquasec/trivy" in line]


class TrivyProxyTest(unittest.TestCase):
    def test_every_run_mounts_the_ca_option_and_cache_and_keeps_the_gate(self):
        for rel, count in FILES.items():
            with self.subTest(rel):
                text = read(rel)
                found = runs(text)
                self.assertEqual(len(found), count)
                for line in found:
                    self.assertIn("-v trivy-cache:/root/.cache/trivy", line)
                    self.assertIn("--cache-dir /root/.cache/trivy", line)
                    # The PowerShell script keeps the scan options in $trivyArgs, shared with a native trivy.
                    options = text if "@trivyArgs" in line else line
                    self.assertRegex(options, r"HIGH,CRITICAL")
                    self.assertRegex(options, r'--exit-code"?,? "?1')
                    ca = re.search(r'@caArgs|"\$\{ca\[@\]\}"', line)
                    self.assertIsNotNone(ca)
                    self.assertLess(ca.start(), line.index("aquasec/trivy"))  # a docker option, not a trivy one

    def test_ca_is_added_only_when_the_file_exists(self):
        for rel, count in FILES.items():
            with self.subTest(rel):
                text = read(rel)
                guards = re.findall(r"if \[ -f \.run/corp-ca\.pem \]|Test-Path \$caFile -PathType Leaf", text)
                self.assertEqual(len(guards), count)
                self.assertEqual(text.count("SSL_CERT_FILE=/certs/corp-ca.pem"), count)
                self.assertEqual(text.count(":/certs/corp-ca.pem:ro"), count)

    def test_verification_is_never_disabled(self):
        for rel in [*FILES, ".github/workflows/emulator-pipeline.yml", "scripts/export_corp_ca.ps1"]:
            with self.subTest(rel):
                self.assertNotRegex(read(rel), r"--insecure|--skip-db-update|GOINSECURE|TRIVY_INSECURE")

    def test_scan_stays_before_push(self):
        for rel, first, second in (("scripts/emulator_pipeline.ps1", 'Stage "scan"', 'Stage "push"'),
                                   ("scripts/emulator_pipeline.sh", "run scan ", "run push ")):
            text = read(rel)
            self.assertLess(text.index(first), text.index(second))

    def test_run_directory_is_ignored(self):
        self.assertIn(".run/", read(".gitignore").splitlines())


if __name__ == "__main__":
    unittest.main()
