import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import check_verdict10 as cv  # noqa: E402
import stamp_live_run as sl  # noqa: E402


def w(root, rel, text):
    f = Path(root) / rel
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_text(text, encoding="utf-8")


class StampTest(unittest.TestCase):
    def test_pass_only_with_result_line(self):
        with tempfile.TemporaryDirectory() as d:
            w(d, "logs/m6-live-1.log", "lots of output\nPASS everywhere\n")
            sl.main([d])
            body = (Path(d) / "docs/evidence/live-run.md").read_text()
            self.assertIn("| M6 | NO RESULT LINE |", body)
            self.assertIn("NOT yet exercised", body)
            w(d, "logs/m6-live-2.log", "x\nRESULT: PASS (exit 0)\n")
            import os, time
            os.utime(Path(d) / "logs/m6-live-2.log", (time.time() + 5, time.time() + 5))
            sl.main([d])
            body = (Path(d) / "docs/evidence/live-run.md").read_text()
            self.assertIn("| M6 | PASS |", body)
            self.assertIn("exercised in the M6 live run", body)

    def test_fail_result(self):
        with tempfile.TemporaryDirectory() as d:
            w(d, "logs/m5-deploy-1.log", "RESULT: FAIL (exit 1)\n")
            sl.main([d])
            self.assertIn("| M5 | FAIL |", (Path(d) / "docs/evidence/live-run.md").read_text())


class GateTest(unittest.TestCase):
    def test_empty_tree_fails_with_named_checks(self):
        with tempfile.TemporaryDirectory() as d:
            names = {n for n, ok, _ in cv.check(Path(d), True) if not ok}
            for n in ("A1 docs/CONTEXT_MAP.md names relationships", "X2 docs/AUDIT.md retention and access control", "L1 live-run.md says M6 PASS"):
                self.assertIn(n, names)
            self.assertEqual(cv.main(["--root", d]), 1)

    def test_some_checks_pass_when_files_exist(self):
        with tempfile.TemporaryDirectory() as d:
            w(d, "docs/CONTEXT_MAP.md", "anti-corruption layer, open host service, conformist, shared kernel")
            w(d, "docs/AUDIT.md", "retention and access")
            w(d, "docs/PLAN.md", "## Risk register\nmitigation status")
            w(d, "docs/ESTIMATES_VS_ACTUALS.md", "estimate actual 2026-11-20")
            w(d, "k8s/np.yaml", "kind: NetworkPolicy\nspec:\n  podSelector: {}\n")
            w(d, "scripts/evidence.ps1", "Write-Host 'RESULT: PASS'")
            ok = {n for n, o, _ in cv.check(Path(d), False) if o}
            for n in ("A1 docs/CONTEXT_MAP.md names relationships", "X2 docs/AUDIT.md retention and access control", "P1 PLAN.md has a risk register",
                      "P2 docs/ESTIMATES_VS_ACTUALS.md (dated)", "X1 NetworkPolicy: default deny plus allow only gateway/bff", "E1 evidence.ps1 writes RESULT: PASS|FAIL"):
                self.assertIn(n, ok)


if __name__ == "__main__":
    unittest.main()
