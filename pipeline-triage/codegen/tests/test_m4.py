"""Tests for scripts/check_m4.py (M4 evidence) and its wiring."""
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import check_m4  # noqa: E402


def w(root, rel, text="x"):
    f = Path(root) / rel
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_text(text, encoding="utf-8")


def report(run, fail=0, err=0):
    return f"Test set: X\nTests run: {run}, Failures: {fail}, Errors: {err}, Skipped: 0, Time elapsed: 1 s\n"


def csv(missed, covered):
    return f"GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED\nG,p,C,{missed},{covered}\n"


def module(root, name, pct_covered=80, it=True, bdd=True, jacoco=True):
    w(root, f"{name}/src/main/java/A.java")
    w(root, f"{name}/target/surefire-reports/com.x.AServiceTest.txt", report(10))
    if it:
        w(root, f"{name}/target/failsafe-reports/com.x.RepoIT.txt", report(3))
    if bdd:
        w(root, f"{name}/src/test/resources/features/a.feature", "Feature: a")
        w(root, f"{name}/target/surefire-reports/com.x.RunCucumberTest.txt", report(4))
    if jacoco:
        w(root, f"{name}/target/site/jacoco/jacoco.csv", csv(100 - pct_covered, pct_covered))


class CheckM4Test(unittest.TestCase):
    def run_check(self, d, capsys=None):
        return check_m4.main(["--root", str(d)])

    def test_passes_when_tests_integration_bdd_and_coverage_are_all_good(self):
        with tempfile.TemporaryDirectory() as d:
            module(d, "incident-service", 75)
            module(d, "api-gateway", 62)
            self.assertEqual(self.run_check(d), 0)

    def test_fails_when_one_module_is_below_60_percent(self):
        with tempfile.TemporaryDirectory() as d:
            module(d, "incident-service", 75)
            module(d, "diagnosis-service", 59)
            self.assertEqual(self.run_check(d), 1)

    def test_fails_when_a_module_has_no_jacoco_report(self):
        with tempfile.TemporaryDirectory() as d:
            module(d, "incident-service", 80)
            module(d, "api-gateway", jacoco=False)
            self.assertEqual(self.run_check(d), 1)

    def test_fails_when_integration_tests_did_not_run(self):
        with tempfile.TemporaryDirectory() as d:
            module(d, "incident-service", 80, it=False)
            self.assertEqual(self.run_check(d), 1)

    def test_fails_when_no_bdd_ran(self):
        with tempfile.TemporaryDirectory() as d:
            module(d, "incident-service", 80, bdd=False)
            self.assertEqual(self.run_check(d), 1)

    def test_fails_on_any_test_failure_or_error(self):
        with tempfile.TemporaryDirectory() as d:
            module(d, "incident-service", 80)
            w(d, "incident-service/target/surefire-reports/com.x.BrokenTest.txt", report(5, err=1))
            self.assertEqual(self.run_check(d), 1)

    def test_fails_with_no_reports_at_all(self):
        with tempfile.TemporaryDirectory() as d:
            w(d, "incident-service/src/main/java/A.java")
            self.assertEqual(self.run_check(d), 1)


class M4WiringTest(unittest.TestCase):
    def test_evidence_run_all_gate_skill_and_packager_know_m4(self):
        ev = (ROOT / "scripts/evidence.ps1").read_text(encoding="utf-8")
        self.assertIn("mvn -B -ntp verify", ev)
        self.assertIn("check_m4.py", ev)
        self.assertIn("m4-verify-", ev)
        self.assertLess(ev.index("docker compose down"), ev.index("mvn -B -ntp verify"))  # memory is freed first
        self.assertRegex((ROOT / "scripts/run-all.ps1").read_text(encoding="utf-8"), r'M4\s*=\s*@\{[^}]*evidence = "-M4"')
        skill = (ROOT / ".claude/skills/milestone-gate/SKILL.md").read_text(encoding="utf-8")
        for needle in ("logs/m4-verify-*.log", "M4 CHECK PASS", "COVERAGE PASS", "Do NOT run `mvn verify` yourself"):
            self.assertIn(needle, skill)
        self.assertIn("m4-verify-*.log", (ROOT / "scripts/package_submission.py").read_text(encoding="utf-8"))
        self.assertIn("allowedTools", (ROOT / "scripts/gate.ps1").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
