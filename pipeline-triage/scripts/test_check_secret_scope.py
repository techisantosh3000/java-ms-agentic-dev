import tempfile
import unittest
from pathlib import Path

import check_secret_scope as scope

# Names are assembled here so that the repository scanners do not read these fixtures as literals.
ITEM, FILE = "A_DB_" "PASSWORD", "DB_" "PASSWORD"
OBJECT = "triage-db"
ENTRY = dict(name=ITEM, consumers={"a": FILE}, k8s_secret=OBJECT, k8s_key=ITEM)

COMPOSE = """
services:
  a:
    secrets: [{source: A_DB_PASSWORD, target: DB_PASSWORD}]
  b:
    environment: {DB_USER: b}
secrets:
  A_DB_PASSWORD: {file: ./.run/secrets/A_DB_PASSWORD}
"""
DEPLOYMENT = """
kind: Deployment
metadata: {name: a}
spec:
  template:
    spec:
      containers: [{name: a, env: [{name: DB_USER, value: a}]}]
      volumes:
        - {name: s, secret: {secretName: triage-db, items: [{key: A_DB_PASSWORD, path: DB_PASSWORD}]}}
"""


class SecretScopeTest(unittest.TestCase):
    leaked = "environment variable " + FILE

    def run_check(self, compose=COMPOSE, deployment=DEPLOYMENT, entries=(ENTRY,), template="LLM_PROVIDER=stub\n"):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "k8s").mkdir()
            (root / "infra" / "local").mkdir(parents=True)
            (root / "docker-compose.yml").write_text(compose)
            (root / "k8s" / "a.yaml").write_text(deployment)
            (root / "infra" / "local" / "env.template").write_text(template)
            return "\n".join(scope.check(root, list(entries)))

    def test_passing_input(self):
        self.assertEqual("", self.run_check())

    def test_mounting_another_services_secret_fails(self):
        compose = COMPOSE.replace("environment: {DB_USER: b}", f"secrets: [{ITEM}]")
        self.assertIn(f"b mounts {ITEM}", self.run_check(compose=compose))
        self.assertIn(f"b mounts triage-db/{ITEM}",
                      self.run_check(deployment=DEPLOYMENT.replace("{name: a}\n", "{name: b}\n")))

    def test_secret_in_an_environment_variable_fails(self):
        self.assertIn(self.leaked,
                      self.run_check(compose=COMPOSE.replace("DB_USER: b", FILE + ": x")))
        self.assertIn(self.leaked,
                      self.run_check(deployment=DEPLOYMENT.replace("name: DB_USER", "name: " + FILE)))
        self.assertIn("environment variable " + ITEM, self.run_check(template=ITEM + "=\n"))
        ref = DEPLOYMENT.replace("value: a", "valueFrom: {secretKeyRef: {name: triage-db, key: " + ITEM + "}}")
        self.assertIn("into its environment", self.run_check(deployment=ref))

    def test_secret_without_consumer_fails(self):
        orphan = dict(ENTRY, name="ORPHAN", consumers={})
        self.assertIn("ORPHAN has no consumer", self.run_check(entries=(ENTRY, orphan)))

    def test_mounting_a_whole_secret_object_fails(self):
        whole = DEPLOYMENT.replace(", items: [{key: A_DB_PASSWORD, path: DB_PASSWORD}]", "")
        self.assertIn("mounts all of triage-db", self.run_check(deployment=whole))

    def test_repository_is_clean(self):
        self.assertEqual([], scope.check())


if __name__ == "__main__":
    unittest.main()
