import contextlib
import io
import json
import re
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import rotate_drill as rd  # puts scripts/secrets on the path
import kc_rotate as kc

ADMIN_ITEM = kc.ADMIN_FILE


class FakeStack:
    """Postgres, Keycloak and Compose as far as the drill sees them: each accepts exactly one value.

    The fake runner executes the real kc_rotate.py against the fake Keycloak.
    """

    def __init__(self, store, keep_old_database_password=False, keep_old_client_secret=False, unreachable=None):
        self.store, self.keep_old, self.commands = store, keep_old_database_password, []
        self.keep_old_client, self.unreachable = keep_old_client_secret, unreachable
        self.database = {(store / rd.DB_ITEM).read_text()}
        self.client = (store / rd.CLIENT_ITEM).read_text()
        self.clients = {self.client}
        self.hosts, self.output = [], ""

    def run(self, command, stdin=None):
        self.commands.append(command)
        if command == rd.ALTER_ROLE:
            new = (self.store / rd.DB_ITEM).read_text()
            self.database = (self.database | {new}) if self.keep_old else {new}
        if command == rd.LOGIN:
            return 0 if stdin.strip() in self.database else 2
        return 0

    def capture(self, command):
        self.commands.append(command)
        if self.unreachable:
            return self.unreachable()
        arguments = command[command.index("scripts/secrets/kc_rotate.py") + 1:]
        with contextlib.redirect_stdout(io.StringIO()) as out:
            code = kc.main(arguments, request=self.request, mount=self.store)
        self.output += out.getvalue()
        return code, out.getvalue()

    def request(self, method, url, form=None, body=None, token=None, host=None):
        assert url.startswith("http://keycloak:8180/"), url
        self.hosts.append(host)
        if "/realms/master/" in url:
            return 200, {"access_token": "t"}
        if url.endswith("/client-secret"):
            return 200, {"type": "secret", "value": self.client}
        if method == "GET":
            return 200, [{"id": "1", "clientId": rd.CLIENT, "publicClient": False}]
        if method == "PUT":
            self.client = body["secret"]
            self.clients = (self.clients | {self.client}) if self.keep_old_client else {self.client}
            return 204, None
        return (200 if form["client_secret"] in self.clients else 401), {}


class RotateDrillTest(unittest.TestCase):
    def setUp(self):
        environment = mock.patch.dict(kc.os.environ, {"KEYCLOAK_URL": "http://keycloak:8180",
                                                      "KEYCLOAK_PUBLIC_URL": "http://localhost:8180"})
        environment.start()
        self.addCleanup(environment.stop)

    def drill(self, **options):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        store = self.root / "secrets"
        rd.ts.init(store)
        # init leaves external items empty; the admin password is generated, so every value below is non-empty.
        self.before = {p.name: p.read_text() for p in store.iterdir()}
        stack = FakeStack(store, **options)
        return store, stack, rd.Drill(store, run=stack.run, capture=stack.capture)

    def run_main(self, drill):
        with contextlib.redirect_stdout(io.StringIO()) as out, contextlib.redirect_stderr(out):
            code = rd.main([], drill=drill, report_dir=self.root / "evidence")
        [report] = (self.root / "evidence").glob("rotation-*.md")
        return code, out.getvalue(), report.read_text()

    def assert_no_value(self, store, *texts):
        """Neither the given texts nor any evidence file contains a string read from the fake secret files."""
        values = [v for name in (rd.DB_ITEM, rd.CLIENT_ITEM, ADMIN_ITEM)
                  for v in (self.before[name], (store / name).read_text())]
        evidence = [p.read_text(encoding="utf-8", errors="replace")
                    for directory in (self.root / "evidence", rd.REPORT_DIR) if directory.is_dir()
                    for p in directory.rglob("*") if p.is_file()]
        for value in values:
            self.assertFalse(any(value in text for text in [*texts, *evidence]), "a secret value leaked")

    def test_passing_in_network_run_rotates_both_and_never_exposes_a_value(self):
        store, stack, drill = self.drill()
        code, output, report = self.run_main(drill)
        self.assertEqual(0, code, report)
        for expected in ("RESULT: PASS", "Smoke test: PASS", rd.NETWORK_NOTE, "| Keycloak admin token obtained | ok |",
                         "| sign-in with the new client secret works | ok |",
                         "| sign-in with the old client secret fails | ok |"):
            self.assertIn(expected, report)
        [keycloak] = [c for c in stack.commands if "scripts/secrets/kc_rotate.py" in c]
        self.assertEqual(rd.KC_ROTATE + [rd.CLIENT, rd.CLIENT_ITEM], keycloak[:len(rd.KC_ROTATE) + 2])
        self.assertEqual({"localhost:8180"}, set(stack.hosts))
        rows = re.findall(r"(?m)^\| `\w+` \| (\S+) \| (\S+) \|$", report)
        self.assertEqual(2, len(rows))
        for fingerprint in (f for row in rows for f in row):
            self.assertRegex(fingerprint, r"^[0-9a-f]{8}$")
        commands = " ".join(" ".join(c) for c in stack.commands) + rd.ALTER_ROLE_SQL
        self.assert_no_value(store, output, report, stack.output, commands)
        for name in (rd.DB_ITEM, rd.CLIENT_ITEM):
            self.assertFalse(self.before[name] == (store / name).read_text(), name)
        self.assertFalse(drill.state.exists())

    def test_an_old_client_secret_that_is_still_accepted_fails_the_drill(self):
        store, stack, drill = self.drill(keep_old_client_secret=True)
        code, output, report = self.run_main(drill)
        self.assertEqual(1, code)
        self.assertIn("| sign-in with the old client secret fails | FAILED |", report)
        self.assertIn("Smoke test: not run", report)
        self.assertIn("RESULT: FAIL", report)
        # Keycloak took the new value, so the file keeps it.
        self.assertTrue(stack.client == (store / rd.CLIENT_ITEM).read_text())
        self.assert_no_value(store, output, report, stack.output)

    def test_an_unreachable_runner_names_the_command_and_restores_the_file(self):
        def no_docker():
            raise FileNotFoundError("docker")

        def timeout():
            raise subprocess.TimeoutExpired("docker", 900)

        for unreachable in (no_docker, timeout, lambda: (1, "")):
            store, _, drill = self.drill(unreachable=unreachable)
            code, output, report = self.run_main(drill)
            self.assertEqual(1, code)
            self.assertIn("Command: " + " ".join(rd.KC_ROTATE), output)
            self.assertIn("RESULT: FAIL", report)
            self.assertTrue(self.before[rd.CLIENT_ITEM] == (store / rd.CLIENT_ITEM).read_text())
            self.assert_no_value(store, output, report)

    def test_a_connection_error_inside_the_network_reports_only_its_type(self):
        store, stack, drill = self.drill()

        def reset(*args, **kwargs):
            raise ConnectionResetError("detail that is not repeated")

        stack.request = reset
        code, output, report = self.run_main(drill)
        self.assertEqual(1, code)
        self.assertIn("kc_rotate.py failed: ConnectionResetError", report)
        self.assertNotIn("detail that", output + report + stack.output)
        self.assertTrue(self.before[rd.CLIENT_ITEM] == (store / rd.CLIENT_ITEM).read_text())

    def test_a_rerun_does_not_repeat_the_database_steps(self):
        store, stack, drill = self.drill(unreachable=lambda: (1, ""))
        self.assertFalse(drill.execute())
        rotated = (store / rd.DB_ITEM).read_text()
        state = drill.state.read_text()
        self.assertEqual({"at", "old", "new", "steps"}, set(json.loads(state)["database"]))
        self.assert_no_value(store, state)

        stack.unreachable, stack.commands = None, []
        code, _, report = self.run_main(rd.Drill(store, run=stack.run, capture=stack.capture))
        self.assertEqual(0, code, report)
        self.assertNotIn(rd.ALTER_ROLE, stack.commands)
        self.assertNotIn(rd.RESTART, stack.commands)
        self.assertTrue(rotated == (store / rd.DB_ITEM).read_text())
        self.assertIn("| the old database password is rejected | ok |", report)
        self.assertIn("carried over from the run at", report)
        self.assertFalse(drill.state.exists())

    def test_a_failed_smoke_test_fails_the_drill(self):
        _, stack, drill = self.drill()
        drill.run = lambda command, stdin=None: 1 if command == rd.SMOKE_IN_NETWORK else stack.run(command, stdin)
        code, _, report = self.run_main(drill)
        self.assertEqual(1, code)
        self.assertIn("Smoke test: FAIL", report)
        self.assertIn("RESULT: FAIL", report)

    def test_an_old_password_that_still_works_fails_the_drill(self):
        _, _, drill = self.drill(keep_old_database_password=True)
        code, _, report = self.run_main(drill)
        self.assertEqual(1, code)
        self.assertIn("| the old database password is rejected | FAILED |", report)
        self.assertIn("RESULT: FAIL", report)

    def test_a_failed_alter_role_restores_the_old_value(self):
        store, _, drill = self.drill()
        drill.run = lambda command, stdin=None: 1
        self.assertFalse(drill.execute())
        self.assertTrue(self.before[rd.DB_ITEM] == (store / rd.DB_ITEM).read_text())
        self.assertFalse(drill.state.exists())


if __name__ == "__main__":
    unittest.main()
