"""Static checks that infra/terraform/aws and k8s/overlays/aws agree. Standard library only; nothing is applied.

Run: python scripts/test_aws_config.py
"""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
AWS = ROOT / "infra" / "terraform" / "aws"
OVERLAY = ROOT / "k8s" / "overlays" / "aws"


def read(path):
    return path.read_text(encoding="utf-8")


class AwsConfigTest(unittest.TestCase):

    def test_every_external_secret_reads_a_secret_that_terraform_creates(self):
        secrets = read(AWS / "modules" / "secrets" / "main.tf")
        declared = re.search(r"secret_keys = toset\(\[(.*?)\]\)", secrets).group(1)
        created = {"pipeline-triage/" + name for name in re.findall(r'"([^"]+)"', declared)}
        wanted = set(re.findall(r"key: (pipeline-triage/\S+)", read(OVERLAY / "external-secrets.yaml")))

        self.assertEqual(created, wanted)

    def test_every_secret_the_services_read_has_an_external_secret(self):
        base = "".join(read(p) for p in (ROOT / "k8s" / "base").glob("*.yaml"))
        referenced = set(re.findall(r"(?:secretName:|secret: \{name:) (triage-[\w-]+)", base))
        provided = set(re.findall(r"target:\s*\n\s*name: (\S+)", read(OVERLAY / "external-secrets.yaml")))

        self.assertTrue(referenced)
        self.assertLessEqual(referenced, provided)

    def test_no_credentials_in_the_aws_configuration(self):
        for path in [*AWS.rglob("*.tf"), *OVERLAY.glob("*.yaml")]:
            if ".terraform" in path.parts:
                continue
            text = read(path)
            self.assertNotRegex(text, r"(?m)^\s*(access_key|secret_key|token|profile)\s*=\s*\"", str(path))
            self.assertNotRegex(text, r"(?m)^\s*(password|auth_token)\s*=\s*\"", str(path))
            self.assertNotRegex(text, r"AK" + r"IA[0-9A-Z]{16}", str(path))

    def test_the_archive_user_may_list_the_bucket(self):
        # Without s3:ListBucket a HEAD on a missing object answers 403 and the log-url endpoint fails instead of 404.
        self.assertIn('"s3:ListBucket"', read(AWS / "modules" / "object-store" / "main.tf"))

    def test_the_cloud_evidence_script_is_plain_ascii_and_only_touches_the_emulator(self):
        raw = (ROOT / "scripts" / "cloud-evidence.ps1").read_bytes()
        text = raw.decode("ascii")  # fails on a BOM or any non-ASCII byte

        self.assertNotRegex(text, r"(?m)^[^#<]*terraform\b.*\bdestroy\b(?!\")")
        self.assertEqual(["s3-emulator"], re.findall(r"up -d --no-deps --wait .* (\S+) \}", text))
        self.assertNotIn("-plugin-dir", text)
        for verdict in ("CLOUD SMOKE PASS", "CLOUD SMOKE FAIL", "stop s3-emulator"):
            self.assertIn(verdict, text)

    def test_minio_is_replaced_by_one_pinned_emulator(self):
        deployed = [ROOT / "docker-compose.yml", *(ROOT / "k8s").rglob("*.yaml")]
        text = "".join(read(p) for p in deployed)

        self.assertNotIn("minio", text.lower())
        self.assertEqual({"localstack/localstack:4.14"}, set(re.findall(r"image: (localstack/\S+)", text)))
        self.assertNotIn("LOCALSTACK_AUTH_TOKEN", text)

    def test_the_emulator_manifest_is_restricted_and_wired(self):
        base = ROOT / "k8s" / "base"
        manifest = read(base / "s3-emulator.yaml")

        for setting in (r"runAsNonRoot: true", r"type: RuntimeDefault", r"allowPrivilegeEscalation: false",
                        r'drop: \["ALL"\]', r"automountServiceAccountToken: false",
                        r"limits:\s+cpu: \S+\s+memory: 512Mi"):
            self.assertRegex(manifest, setting)
        # Named ports and volume mounts must resolve inside the file.
        self.assertEqual({"s3"}, set(re.findall(r"(?:targetPort|port): ([a-z]\w*)", manifest)))
        self.assertRegex(manifest, r"- name: s3\s+containerPort: 4566")
        volumes = manifest.split("volumes:")[1].split("containers:")[0]
        mounts = manifest.split("volumeMounts:")[1].split("securityContext:")[0]
        names = r"- name: (\S+)"
        self.assertEqual(set(re.findall(names, volumes)), set(re.findall(names, mounts)))
        self.assertIn("- s3-emulator.yaml", read(base / "kustomization.yaml"))
        self.assertRegex(read(base / "ingress.yaml"), r"name: s3-emulator\s+port:\s+name: s3\b")
        self.assertIn("name: allow-s3-emulator", read(base / "networkpolicy.yaml"))

    def test_the_emulator_example_pins_a_validated_provider(self):
        # The lock decides which cached provider the one-off evidence run uses; no override file may be needed.
        lock = read(AWS / "examples" / "local-emulator" / ".terraform.lock.hcl")

        self.assertRegex(lock, r'version\s*=\s*"5\.99\.1"\s+constraints\s*=\s*"~> 5\.80"\s+hashes')
        self.assertEqual([], list(AWS.rglob("*_override.tf")))

    def test_the_m5_evidence_validates_terraform(self):
        evidence = read(ROOT / "scripts" / "evidence.ps1")

        self.assertIn("terraform-validate.log", evidence)
        self.assertIn("infra/terraform/aws", evidence)


if __name__ == "__main__":
    unittest.main()
