"""Static checks: the post-deploy smoke stage stores its result, and every service has its own audit volume."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APPS = ("ingestion-service", "incident-service", "diagnosis-service", "remediation-service",
        "notification-service", "api-gateway", "bff")
AUDIT = "/var/log/triage/audit"


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


class DeploySmokeTest(unittest.TestCase):
    def test_both_deployments_run_the_checks_and_store_a_result(self):
        for path in ("scripts/deploy_local.ps1", ".github/workflows/cd-local.yml"):
            text = read(path)
            for needed in ("scripts/check_ports.py", "scripts/smoke_test.py", "scripts/check_traces.py",
                           "evidence/deploy/smoke-", "RESULT: $result", '$result = "FAIL"'):
                self.assertIn(needed, text, path)

    def test_the_workflow_is_manual_and_uploads_even_after_a_failure(self):
        cd = read(".github/workflows/cd-local.yml")
        self.assertNotIn("\n  push:", cd)
        self.assertRegex(cd, r"if: always\(\)\s+uses: actions/upload-artifact@v\d+\.\d+\.\d+")


class AuditVolumeTest(unittest.TestCase):
    def test_compose_has_one_volume_per_service_mounted_once(self):
        compose = read("docker-compose.yml")
        for app in APPS:
            self.assertEqual(1, len(re.findall(rf"- {app}-audit:{AUDIT}\s", compose)), app)
            self.assertEqual(1, len(re.findall(rf"(?<![\w-]){app}-audit:{AUDIT}", compose)), app)
            self.assertRegex(compose, rf"(?m)^  {app}-audit:$")

    def test_kubernetes_has_one_claim_per_service(self):
        for app in APPS:
            manifest = read(f"k8s/base/{app}.yaml")
            self.assertEqual(1, manifest.count(f"claimName: {app}-audit"), app)
            self.assertIn("kind: PersistentVolumeClaim", manifest)
            self.assertIn(f"mountPath: {AUDIT}", manifest)

    def test_images_create_the_directory_for_the_app_user(self):
        for app in APPS:
            self.assertIn(f"chown 10001:10001 {AUDIT}", read(f"{app}/Dockerfile"), app)


if __name__ == "__main__":
    unittest.main()
