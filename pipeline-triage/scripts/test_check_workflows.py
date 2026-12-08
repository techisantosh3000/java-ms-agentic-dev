"""scripts/check_workflows.py: passing and failing YAML. Fake values are built at run time."""
import json
import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_workflows as cw  # noqa: E402

FAKE = "fake" + "value1"
PW = "PASS" + "WORD"    # split so that the repository scanners do not read these fixtures as credentials
KEY = "API_" + "KEY"
PASSING = """\
permissions:
  id-token: write
jobs:
  a:
    steps:
      - uses: docker/login-action@v3
        with:
          password: ${{ secrets.GITHUB_TOKEN }}
      - run: docker run -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" -p 5432:5432 postgres:16
      - run: mvn -pl bff -am test -Ddb.password=${DB_PASSWORD}
      - run: curl -H "Authorization: Bearer $TOKEN" http://localhost
      - env:
          API_KEY:
          DB_PASSWORD: ${DB_PASSWORD:?set it}
"""


def run(text: str, name: str = ".github/workflows/x.yml") -> list[str]:
    with tempfile.TemporaryDirectory() as d:
        path = Path(d, name)
        path.parent.mkdir(parents=True)
        path.write_text(text, encoding="utf-8")
        return cw.check(Path(d))


class CheckWorkflowsTest(unittest.TestCase):
    def test_references_pass(self):
        self.assertEqual([], run(PASSING))

    def test_literals_fail(self):
        for line in (f"POSTGRES_{PW}: {FAKE}", f"KEYCLOAK_ADMIN_{PW}: '{FAKE}'", f"{KEY}={FAKE}",
                     f"run: docker run -e CLIENT_SECRET={FAKE} img", f"run: mvn -Dsonar.login={FAKE}",
                     f"run: tool --password {FAKE}", f"run: mysql -p{FAKE}",
                     f"run: psql postgresql://app:{FAKE}@db/app", f'run: curl -H "Authorization: Bearer {FAKE}"',
                     f"{PW}: ${{DB_{PW}:-{FAKE}}}", f"# {PW.lower()}: {FAKE}", "value: " + "0f" * 12, "value: " + "aB3d" * 6):
            with self.subTest(rule=line.split()[0]):
                self.assertTrue(run(f"steps:\n  - {line}\n"))

    def test_findings_never_show_the_value(self):
        self.assertNotIn(FAKE, " ".join(run(f"password: {FAKE}\n")))

    def test_realm_needs_placeholders(self):
        def realm(value):
            return json.dumps({"users": [{"credentials": [{"type": "password", "value": value}]}]})
        name = "infra/local/keycloak/a-realm.json"
        self.assertTrue(run(realm(FAKE), name))
        self.assertEqual([], run(realm("${USER_PW}"), name))

    def test_repository_is_clean(self):
        self.assertEqual([], cw.check(cw.ROOT))


if __name__ == "__main__":
    unittest.main()
