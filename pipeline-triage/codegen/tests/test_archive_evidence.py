import sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import archive_evidence as A


class ArchiveTest(unittest.TestCase):
    def mk(self):
        d = Path(tempfile.mkdtemp())
        (d / "docs/evidence").mkdir(parents=True)
        (d / "docs/evidence/live-run.md").write_text("M6\nRESULT: PASS\n")
        (d / "logs").mkdir()
        (d / "logs/m4.log").write_text("ok")
        (d / ".env").write_text("SECRET=x")
        (d / "docs/evidence/.env.local").write_text("SECRET=y")
        return d

    def test_archive_and_manifest(self):
        d = self.mk()
        rc, msg = A.archive(d, "t1", A.DEFAULT_GLOBS)
        self.assertEqual(rc, 0, msg)
        mf = (d / "evidence-archive/t1/MANIFEST.txt").read_text()
        self.assertIn("docs/evidence/live-run.md", mf)
        self.assertNotIn(".env", mf)
        self.assertIn("m6_pass_files: live-run.md", mf)

    def test_no_overwrite_and_empty(self):
        d = self.mk()
        self.assertEqual(A.archive(d, "t1", A.DEFAULT_GLOBS)[0], 0)
        self.assertEqual(A.archive(d, "t1", A.DEFAULT_GLOBS)[0], 2)
        e = Path(tempfile.mkdtemp())
        self.assertEqual(A.archive(e, "x", A.DEFAULT_GLOBS)[0], 1)

    def test_archive_not_rearchived(self):
        d = self.mk()
        A.archive(d, "t1", A.DEFAULT_GLOBS)
        rc, _ = A.archive(d, "t2", A.DEFAULT_GLOBS)
        self.assertNotIn("evidence-archive", (d / "evidence-archive/t2/MANIFEST.txt").read_text())


if __name__ == "__main__":
    unittest.main()
