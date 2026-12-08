"""data_evidence.py and backup_restore_drill.py against a fake runner: no Docker, no database."""
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import backup_restore_drill  # noqa: E402
import data_evidence  # noqa: E402


class FakeRunner:
    def __init__(self, rows=3, restored_rows=3, plan="Index Scan using ix", fail=None):
        self.rows, self.restored_rows, self.plan, self.fail = rows, restored_rows, plan, fail
        self.calls = []

    def __call__(self, args):
        self.calls.append(args)
        if self.fail and self.fail in args:
            raise RuntimeError("boom")
        if "psql" not in args:
            return ""
        sql, database = args[-1], args[args.index("-d") + 1]
        if "information_schema" in sql:
            return "some_table\ndiagnosis\n"
        if "count(*)" in sql:
            return str(self.restored_rows if database.startswith("drill_") else self.rows)
        return self.plan if sql.startswith("EXPLAIN") else ""


class DataEvidenceTest(unittest.TestCase):
    def test_writes_plans_indexes_and_counts(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(0, data_evidence.collect(FakeRunner(), Path(tmp)))
            names = {p.name for p in (Path(tmp) / data_evidence.OUT).iterdir()}
        self.assertTrue({"row-counts.md", "indexes.md", "explain-diagnosis-by-incident.md"} <= names)
        self.assertEqual(len(data_evidence.HOT_QUERIES), sum(n.startswith("explain-") for n in names))

    def test_flags_a_sequential_scan_only_on_a_large_table(self):
        with tempfile.TemporaryDirectory() as tmp:
            data_evidence.collect(FakeRunner(rows=20_000, plan="Seq Scan on diagnosis"), Path(tmp))
            text = (Path(tmp) / data_evidence.OUT / "explain-diagnosis-by-incident.md").read_text(encoding="utf-8")
        self.assertIn("REVIEW", text)


class DrillTest(unittest.TestCase):
    def drill(self, runner):
        with tempfile.TemporaryDirectory() as tmp:
            code = backup_restore_drill.drill(runner, Path(tmp), "t1")
            return code, (Path(tmp) / data_evidence.OUT / "backup-restore.md").read_text(encoding="utf-8")

    def test_equal_counts_pass_and_no_password_is_passed(self):
        runner = FakeRunner()
        code, report = self.drill(runner)
        self.assertEqual(0, code)
        self.assertIn("RESULT: PASS", report)
        self.assertFalse([a for call in runner.calls for a in call if "password" in a.lower()])

    def test_different_counts_fail(self):
        code, report = self.drill(FakeRunner(restored_rows=2))
        self.assertEqual(1, code)
        self.assertIn("RESULT: FAIL", report)

    def test_a_database_that_was_not_created_is_never_dropped(self):
        runner = FakeRunner(fail="createdb")
        code, report = self.drill(runner)
        self.assertEqual(1, code)
        self.assertIn("boom", report)
        self.assertFalse([call for call in runner.calls if "dropdb" in call])


if __name__ == "__main__":
    unittest.main()
