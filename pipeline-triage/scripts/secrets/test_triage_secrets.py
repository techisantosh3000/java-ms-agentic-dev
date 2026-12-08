import base64
import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parent))
import k8s_apply  # noqa: E402
import manifest  # noqa: E402
import triage_secrets as ts  # noqa: E402


class TriageSecretsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = Path(self.tmp.name) / "secrets"
        self.entries = manifest.local(manifest.load())

    def values(self):
        return {p.name: p.read_text() for p in self.store.iterdir()}

    def run_main(self, *argv):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = ts.main(list(argv), store=self.store)
        return code, out.getvalue()

    def test_init_creates_strong_distinct_values_and_keeps_existing_ones(self):
        ts.init(self.store, self.entries)
        first = self.values()
        self.assertEqual({e["name"] for e in self.entries}, set(first))
        generated = [first[e["name"]] for e in self.entries if e["source"] == "generated"]
        self.assertTrue(all(ts.strong(v) for v in generated))
        self.assertEqual(len(generated), len(set(generated)))
        self.assertEqual("", first["SLACK_WEBHOOK_URL"])
        self.assertEqual([], ts.init(self.store, self.entries))
        self.assertEqual(first, self.values())

    def test_verify_reports_missing_and_weak(self):
        ts.init(self.store, self.entries)
        self.assertEqual([], ts.verify(self.store, self.entries))
        (self.store / "POSTGRES_PASSWORD").write_text("a" * 40)
        (self.store / "TRIAGE_DEV_PASSWORD").unlink()
        self.assertEqual(["POSTGRES_PASSWORD: too weak", "TRIAGE_DEV_PASSWORD: no file"],
                         ts.verify(self.store, self.entries))

    def test_no_command_prints_a_value_and_the_rotation_log_holds_fingerprints_only(self):
        _, output = self.run_main("init")
        before = self.values()
        for argv in (["list"], ["verify"], ["rotate", "--all"]):
            code, text = self.run_main(*argv)
            self.assertEqual(0, code)
            output += text
        after = self.values()
        log = (self.store.parent / "rotation.log").read_text()
        for name, value in list(before.items()) + list(after.items()):
            if value:
                self.assertFalse(value in output + log, name)
        self.assertFalse(before["INCIDENT_DB_PASSWORD"] == after["INCIDENT_DB_PASSWORD"])
        self.assertRegex(log.splitlines()[0], r"^\S+ [A-Z0-9_]+ [0-9a-f]{8}$")

    def test_external_and_unknown_secrets_are_not_rotated(self):
        ts.init(self.store, self.entries)
        for name in ("SLACK_WEBHOOK_URL", "NOPE"):
            with self.assertRaises(ValueError):
                ts.rotate([name], self.store, self.entries)

    def test_k8s_apply_sends_objects_on_stdin_only(self):
        ts.init(self.store, self.entries)
        calls = []

        def run(command, **kwargs):
            calls.append((command, kwargs["input"]))
            return SimpleNamespace(returncode=0)

        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, k8s_apply.main([], store=self.store, run=run))
        command, payload = calls[0]
        value = (self.store / "INCIDENT_DB_PASSWORD").read_bytes()
        self.assertFalse(value.decode() in " ".join(command))
        self.assertTrue(base64.b64encode(value) in payload)


if __name__ == "__main__":
    unittest.main()
