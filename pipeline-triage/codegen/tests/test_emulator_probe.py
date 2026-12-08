import sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import emulator_probe as P


class ProbeTest(unittest.TestCase):
    def test_probe_records_pass_and_fail(self):
        def fake(cmd, cwd):
            if cmd[1] == "init":
                return 0, "ok"
            if "aws_cloudtrail.probe" in cmd[-1]:
                return 1, "Error: NotImplemented"
            return 0, "ok"
        rows, err = P.probe(Path("."), fake)
        d = {r[0]: r[2] for r in rows}
        self.assertTrue(d["S3 bucket"]); self.assertFalse(d["CloudTrail trail"])
        out = Path(tempfile.mkdtemp()) / "p.md"
        P.write(rows, out)
        txt = out.read_text()
        self.assertIn("| CloudTrail trail | FAIL | Error: NotImplemented |", txt)
        self.assertIn("10 of 11", txt)

    def test_init_failure(self):
        rows, err = P.probe(Path("."), lambda c, d: (1, "no network"))
        self.assertIsNone(rows)


if __name__ == "__main__":
    unittest.main()
