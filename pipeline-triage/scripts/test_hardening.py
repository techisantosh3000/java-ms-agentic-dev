"""Container and pipeline hardening (no Docker needed). Run: python -m unittest discover -s scripts -p "test_*.py" """
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APPS = ["ingestion-service", "incident-service", "diagnosis-service", "remediation-service", "notification-service",
        "api-gateway", "bff", "frontend"]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8-sig").replace("\r\n", "\n")


class HardeningTest(unittest.TestCase):
    def test_every_dockerfile_runs_as_a_numeric_user_with_labels_and_health_check(self):
        for app in APPS:
            text = read(f"{app}/Dockerfile")
            self.assertRegex(text, r"(?m)^USER \d+:\d+$", app)
            self.assertIn("org.opencontainers.image.title", text, app)
            self.assertIn("HEALTHCHECK", text, app)
            self.assertNotRegex(text, r"(?m)^FROM \S+:latest", app)

    def test_every_application_pod_is_locked_down_and_has_a_disruption_budget(self):
        budgets = read("k8s/base/pdb.yaml")
        for app in APPS:
            text = read(f"k8s/base/{app}.yaml")
            for needed in ("runAsNonRoot: true", "readOnlyRootFilesystem: true", 'drop: ["ALL"]', "RuntimeDefault",
                           "mountPath: /tmp", "livenessProbe", "readinessProbe"):
                self.assertIn(needed, text, f"{app}: {needed}")
            self.assertIn(f"name: {app}\n", budgets)
        for app in ("bff", "frontend"):
            self.assertIn(f"name: {app}\n", read("k8s/base/hpa.yaml"))

    def test_compose_application_containers_are_least_privilege(self):
        compose = read("docker-compose.yml")
        anchor = compose[compose.index("x-service: &service"):compose.index("\nservices:")]
        frontend = compose[compose.index("\n  frontend:"):compose.index("\nvolumes:")]
        for block in (anchor, frontend):
            for needed in ("read_only: true", "cap_drop: [ALL]", "no-new-privileges:true", "restart: unless-stopped"):
                self.assertIn(needed, block)
        self.assertEqual(7, len(re.findall(r"<<: \*service\b", compose)))

    def test_deployment_is_manual_gated_and_can_roll_back(self):
        cd = read(".github/workflows/cd-local.yml")
        self.assertNotIn("workflow_run:", cd)
        for needed in ("workflow_dispatch:", "environment: local-k3s", "rollout undo"):
            self.assertIn(needed, cd)

    def test_ci_has_the_separate_gates_before_images_are_built(self):
        ci = read(".github/workflows/ci.yml")
        needs = re.search(r"(?m)^  image-scan:\n(?:.*\n)*?    needs: \[(.*)\]", ci)[1]
        for job in ("integration", "bff", "frontend", "contract", "docs", "manifests", "terraform-local",
                    "terraform-aws", "secrets-scan", "codeql", "dependency-check", "trivy-fs"):
            self.assertRegex(ci, rf"(?m)^  {job}:$")
            self.assertIn(job, needs)
        for app in APPS:
            self.assertIn(f"- {app}", ci)


if __name__ == "__main__":
    unittest.main()
